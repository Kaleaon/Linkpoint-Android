package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.feature.inventory.TestFeatureInventoryApp
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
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
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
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

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Test
    fun tagEditorDialog_saveCommitsPendingNormalizedDraftWithoutTappingAdd() {
        val (_, outfitsFolder, _) = sampleState()
        var savedTags: List<String>? = null
        var savedColor: InventoryColorLabel? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                InventoryItemTagEditorDialog(
                    target = InventoryTarget.Folder(outfitsFolder),
                    initialEntry = InventoryItemTagEntry(
                        tags = listOf("Formal"),
                        colorLabel = InventoryColorLabel.BLUE,
                    ),
                    suggestedTags = emptyList(),
                    onSave = { tags, color ->
                        savedTags = tags
                        savedColor = color
                    },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_tag_editor_color_purple").performClick()
        composeRule.onNodeWithTag("inventory_tag_editor_input").performTextInput("  Gala   Night  ")
        val _ = composeRule.onNodeWithTag("inventory_item_tag_editor_save").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("Formal", "Gala Night"), savedTags)
        assertEquals(InventoryColorLabel.PURPLE, savedColor)
    }

    @Test
    fun tagEditorDialog_keyboardDoneCommitsDraftAndClearsInput() {
        val (_, outfitsFolder, _) = sampleState()
        var savedTags: List<String>? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                InventoryItemTagEditorDialog(
                    target = InventoryTarget.Folder(outfitsFolder),
                    initialEntry = null,
                    suggestedTags = emptyList(),
                    onSave = { tags, _ -> savedTags = tags },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("inventory_tag_editor_input")
        input.performTextInput("Couture")
        input.performImeAction()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_tag_editor_chip_Couture").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_tag_editor_add").assertIsNotEnabled()

        val _ = composeRule.onNodeWithTag("inventory_item_tag_editor_save").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("Couture"), savedTags)
    }

    @Test
    fun tagEditorDialog_ignoresBlankDuplicateAndOverLimitDraftsOnDoneAndSave() {
        val (_, outfitsFolder, _) = sampleState()
        val existingSevenTags = (1 until InventoryItemTagEntry.MAX_TAGS_PER_ITEM).map { "Tag$it" }
        var savedTags: List<String>? = null
        var savedColor: InventoryColorLabel? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                InventoryItemTagEditorDialog(
                    target = InventoryTarget.Folder(outfitsFolder),
                    initialEntry = InventoryItemTagEntry(
                        tags = existingSevenTags,
                        colorLabel = InventoryColorLabel.GREEN,
                    ),
                    suggestedTags = listOf("Eighth"),
                    onSave = { tags, color ->
                        savedTags = tags
                        savedColor = color
                    },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("inventory_tag_editor_input")

        // Blank draft is ignored on IME Done
        input.performTextInput("   ")
        input.performImeAction()
        composeRule.waitForIdle()
        assertEquals(
            existingSevenTags.size,
            existingSevenTags.count { tag ->
                composeRule.onAllNodesWithTag("inventory_tag_editor_chip_$tag").fetchSemanticsNodes().isNotEmpty()
            },
        )

        // Case-insensitive duplicate draft is ignored on IME Done
        input.performTextClearance()
        input.performTextInput("tag1")
        input.performImeAction()
        composeRule.waitForIdle()
        val _ = composeRule.onAllNodesWithTag("inventory_tag_editor_chip_tag1").assertCountEquals(0)

        // Type a valid 8th draft, then fill the 8th slot via suggestion so the draft is now over-limit
        input.performTextClearance()
        input.performTextInput("Ninth")
        val _ = composeRule.onNodeWithTag("inventory_tag_editor_suggestion_Eighth")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_tag_editor_chip_Eighth").assertExists()

        // Save still succeeds with the 8 committed tags and color, ignoring the over-limit draft
        val _ = composeRule.onNodeWithTag("inventory_item_tag_editor_save").performClick()
        composeRule.waitForIdle()

        assertEquals(existingSevenTags + "Eighth", savedTags)
        assertEquals(InventoryColorLabel.GREEN, savedColor)
    }

    @Test
    fun tagEditorDialog_preservesEditsAndDraftAcrossStateRestoration() {
        val (_, outfitsFolder, _) = sampleState()
        var savedTags: List<String>? = null
        var savedColor: InventoryColorLabel? = null

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                InventoryItemTagEditorDialog(
                    target = InventoryTarget.Folder(outfitsFolder),
                    initialEntry = InventoryItemTagEntry(
                        tags = listOf("Initial"),
                        colorLabel = InventoryColorLabel.BLUE,
                    ),
                    suggestedTags = emptyList(),
                    onSave = { tags, color ->
                        savedTags = tags
                        savedColor = color
                    },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_tag_editor_color_red").performClick()
        val input = composeRule.onNodeWithTag("inventory_tag_editor_input")
        input.performTextInput("AddedTag")
        val _ = composeRule.onNodeWithTag("inventory_tag_editor_add").performClick()
        input.performTextInput("UnsavedDraft")
        composeRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_tag_editor_chip_Initial").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_tag_editor_chip_AddedTag").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_tag_editor_input").assertTextContains("UnsavedDraft")

        val _ = composeRule.onNodeWithTag("inventory_item_tag_editor_save").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("Initial", "AddedTag", "UnsavedDraft"), savedTags)
        assertEquals(InventoryColorLabel.RED, savedColor)
    }

    @Test
    fun smartCollectionDialogs_preserveNameInputAcrossStateRestoration() {
        val preset = InventorySmartCollection(
            id = "user_preset_1",
            name = "Evening Wear",
            isStarter = false,
        )
        var savedNewName: String? = null
        var renamedValue: String? = null

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                SaveSmartCollectionDialog(
                    userPresetCount = 1,
                    onSave = { savedNewName = it },
                    onDismiss = {},
                )
                ManageSmartCollectionDialog(
                    preset = preset,
                    onRename = { renamedValue = it },
                    onDelete = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_save_smart_collection_name_input")
            .performTextInput("Spring Favorites")
        val manageInput = composeRule.onNodeWithTag("inventory_manage_smart_collection_name_input")
        manageInput.performTextClearance()
        manageInput.performTextInput("Gala Wardrobe")
        composeRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_save_smart_collection_confirm").performClick()
        val _ = composeRule.onNodeWithTag("inventory_manage_smart_collection_rename_confirm").performClick()
        composeRule.waitForIdle()

        assertEquals("Spring Favorites", savedNewName)
        assertEquals("Gala Wardrobe", renamedValue)
    }

    @Test
    fun taggingTarget_survivesStateRestorationAndClearsWhenTargetMissing() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val (inv, outfitsFolder, _) = sampleState()
        val previousInventory = app.host.session.inventory.value
        setSessionInventory(app.host.session, inv)

        try {
            lateinit var capturedUiState: InventoryUiState
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                val modalStates = rememberInventoryModalSaveableStates(app.host)
                capturedUiState = InventoryUiState(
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
                    modalSaveableStates = modalStates,
                )
            }
            composeRule.waitForIdle()

            composeRule.runOnUiThread {
                capturedUiState.taggingTarget = InventoryTarget.Folder(outfitsFolder)
            }
            composeRule.waitForIdle()

            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()
            assertEquals(InventoryTarget.Folder(outfitsFolder), capturedUiState.taggingTarget)

            // Removing the target from inventory before recreation clears taggingTarget cleanly
            setSessionInventory(app.host.session, InventoryState())
            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()
            assertNull(capturedUiState.taggingTarget)
        } finally {
            setSessionInventory(app.host.session, previousInventory)
        }
    }
}
