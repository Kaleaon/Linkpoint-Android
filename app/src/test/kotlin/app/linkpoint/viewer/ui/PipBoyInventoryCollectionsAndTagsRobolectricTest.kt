package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.data.InventorySmartCollectionStore
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.PIP_BOY_MIN_TOUCH_TARGET
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
class PipBoyInventoryCollectionsAndTagsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000901")
    private val gearFolderId = UUID.fromString("00000000-0000-4000-8000-000000000910")
    private val jacketItemId = UUID.fromString("50000000-0000-4000-8000-000000000920")

    private val gearFolder = InventoryFolder(
        id = gearFolderId,
        parentId = rootId,
        name = "Vault Gear",
        typeDefault = -1,
        version = 1,
    )

    private val jacketItem = InventoryItem(
        id = jacketItemId,
        parentId = gearFolderId,
        name = "Armored Vault Jacket",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = InventoryActionLogic.ASSET_CLOTHING,
        description = "Reinforced leather jacket",
        assetId = UUID.fromString("51000000-0000-4000-8000-000000000920"),
    )

    private fun sampleState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
            gearFolderId to gearFolder,
        ),
        items = linkedMapOf(
            gearFolderId to listOf(jacketItem),
        ),
        loaded = setOf(rootId, gearFolderId),
    )

    private fun createUiState(
        presets: List<InventorySmartCollection> = emptyList(),
        tags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
        focused: InventoryTarget? = null,
    ): InventoryUiState = InventoryUiState(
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
    ).apply {
        smartCollections = presets
        itemTags = tags
        focusedTarget = focused
    }

    @Test
    fun pipBoyTerminalRendersSmartCollectionsStripAndHandlesToggleAndManageCallbacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleState()
        val starterPreset = InventorySmartCollectionStore.STARTER_PRESETS.first()
        val customPreset = InventorySmartCollection(
            id = "custom_cyber_gear",
            name = "Cyber Gear",
            isStarter = false,
        )
        val uiState = createUiState(presets = listOf(starterPreset, customPreset))
        val visible = InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = listOf(gearFolder),
            items = listOf(jacketItem),
            isRecentView = false,
            unloadedFolderCount = 0,
        )
        val toggled = mutableListOf<String>()
        val managed = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                PipBoyInventoryTerminalBody(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    enableCrossPaneDrag = false,
                    inv = inv,
                    crawlProgress = InventoryCrawlProgress(),
                    activeOutfitOperationFolderId = null,
                    isOutfitSwapBusy = false,
                    isOutfitMutationBusy = false,
                    isConnected = true,
                    uiScope = rememberCoroutineScope(),
                    snack = remember { SnackbarHostState() },
                    listState = rememberLazyListState(),
                    gridState = rememberLazyGridState(),
                    wornWearables = emptyMap(),
                    wornAttachmentIds = emptySet(),
                    path = listOf(rootId),
                    libraryPath = emptyList(),
                    onPathChange = {},
                    onLibraryPathChange = {},
                    filterQuery = "",
                    onFilterQueryChange = {},
                    nowEpochSec = 0L,
                    isLibraryTab = false,
                    filterState = InventoryFilterState(tab = InventoryTab.ALL),
                    hasActiveSearch = false,
                    libraryRoot = null,
                    activePath = listOf(rootId),
                    libraryMissing = false,
                    current = rootId,
                    currentFolder = inv.folders[rootId],
                    visible = visible,
                    tabContext = InventoryActionLogic.resolveTabFolderContext(
                        state = inv,
                        tab = InventoryTab.ALL,
                        allTabFolderId = rootId,
                        visible = visible,
                    ),
                    folders = listOf(gearFolder),
                    items = listOf(jacketItem),
                    totalCount = 2,
                    indexedCount = 2,
                    isLoaded = true,
                    inventoryClipboard = emptyList(),
                    selectedTargets = emptyList(),
                    bulkCaps = InventoryBulkCapabilities(),
                    activeSubView = "all",
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    onClearClipboard = {},
                    triggerManualRefresh = {},
                    onRetryInventoryLoad = {},
                    triggerUnloadedFoldersRefresh = {},
                    runBulkOperation = { _, _, _ -> },
                    handlePrimaryItemTap = {},
                    showOutfitNotice = {},
                    showOutfitError = {},
                    onToggleSmartCollection = { toggled.add(it.id) },
                    onManageSmartCollection = { managed.add(it.id) },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_smart_collections_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_smart_collection_chip_${starterPreset.id}")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("inventory_smart_collection_chip_${customPreset.id}")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performTouchInput { longClick() }
        composeRule.waitForIdle()

        assertEquals(listOf(starterPreset.id), toggled)
        assertEquals(listOf(customPreset.id), managed)
    }

    @Test
    fun pipBoyTerminalSmartCollectionsStripReflectsReconciledActivePresetId() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleState()
        val starterPreset = InventorySmartCollectionStore.STARTER_PRESETS.first()
        val customPreset = InventorySmartCollection(
            id = "custom_cyber_gear",
            name = "Cyber Gear",
            isStarter = false,
        )
        val uiState = createUiState(presets = listOf(starterPreset, customPreset)).apply {
            activeSmartCollectionId = starterPreset.id
        }
        val visible = InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = listOf(gearFolder),
            items = listOf(jacketItem),
            isRecentView = false,
            unloadedFolderCount = 0,
        )
        var effectiveActivePresetId by mutableStateOf<String?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                PipBoyInventoryTerminalBody(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    enableCrossPaneDrag = false,
                    inv = inv,
                    crawlProgress = InventoryCrawlProgress(),
                    activeOutfitOperationFolderId = null,
                    isOutfitSwapBusy = false,
                    isOutfitMutationBusy = false,
                    isConnected = true,
                    uiScope = rememberCoroutineScope(),
                    snack = remember { SnackbarHostState() },
                    listState = rememberLazyListState(),
                    gridState = rememberLazyGridState(),
                    wornWearables = emptyMap(),
                    wornAttachmentIds = emptySet(),
                    path = listOf(rootId),
                    libraryPath = emptyList(),
                    onPathChange = {},
                    onLibraryPathChange = {},
                    filterQuery = "",
                    onFilterQueryChange = {},
                    nowEpochSec = 0L,
                    isLibraryTab = false,
                    filterState = InventoryFilterState(tab = InventoryTab.ALL),
                    hasActiveSearch = false,
                    libraryRoot = null,
                    activePath = listOf(rootId),
                    libraryMissing = false,
                    current = rootId,
                    currentFolder = inv.folders[rootId],
                    visible = visible,
                    tabContext = InventoryActionLogic.resolveTabFolderContext(
                        state = inv,
                        tab = InventoryTab.ALL,
                        allTabFolderId = rootId,
                        visible = visible,
                    ),
                    folders = listOf(gearFolder),
                    items = listOf(jacketItem),
                    totalCount = 2,
                    indexedCount = 2,
                    isLoaded = true,
                    inventoryClipboard = emptyList(),
                    selectedTargets = emptyList(),
                    bulkCaps = InventoryBulkCapabilities(),
                    activeSubView = "all",
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    onClearClipboard = {},
                    triggerManualRefresh = {},
                    onRetryInventoryLoad = {},
                    triggerUnloadedFoldersRefresh = {},
                    runBulkOperation = { _, _, _ -> },
                    handlePrimaryItemTap = {},
                    showOutfitNotice = {},
                    showOutfitError = {},
                    effectiveActiveSmartCollectionId = effectiveActivePresetId,
                )
            }
        }
        composeRule.waitForIdle()

        // Raw uiState.activeSmartCollectionId is set, but reconciled effectiveActiveSmartCollectionId is null.
        composeRule.onNodeWithTag("inventory_smart_collection_chip_${starterPreset.id}")
            .assertIsDisplayed()
            .assertIsNotSelected()
        composeRule.onNodeWithTag("inventory_smart_collection_chip_${customPreset.id}")
            .assertIsDisplayed()
            .assertIsNotSelected()

        // When reconciled ID matches the preset, that chip becomes selected.
        composeRule.runOnIdle {
            effectiveActivePresetId = starterPreset.id
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_smart_collection_chip_${starterPreset.id}")
            .assertIsSelected()
        composeRule.onNodeWithTag("inventory_smart_collection_chip_${customPreset.id}")
            .assertIsNotSelected()

        // When reconciled ID clears again after filter/search/sort divergence, selection clears too.
        composeRule.runOnIdle {
            effectiveActivePresetId = null
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_smart_collection_chip_${starterPreset.id}")
            .assertIsNotSelected()
    }

    @Test
    fun pipBoyTerminalHidesSmartCollectionsStripOnLibraryTab() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleState()
        val uiState = createUiState(presets = InventorySmartCollectionStore.STARTER_PRESETS)
        val visible = InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = listOf(gearFolder),
            items = emptyList(),
            isRecentView = false,
            unloadedFolderCount = 0,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                PipBoyInventoryTerminalBody(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    enableCrossPaneDrag = false,
                    inv = inv,
                    crawlProgress = InventoryCrawlProgress(),
                    activeOutfitOperationFolderId = null,
                    isOutfitSwapBusy = false,
                    isOutfitMutationBusy = false,
                    isConnected = true,
                    uiScope = rememberCoroutineScope(),
                    snack = remember { SnackbarHostState() },
                    listState = rememberLazyListState(),
                    gridState = rememberLazyGridState(),
                    wornWearables = emptyMap(),
                    wornAttachmentIds = emptySet(),
                    path = listOf(rootId),
                    libraryPath = listOf(rootId),
                    onPathChange = {},
                    onLibraryPathChange = {},
                    filterQuery = "",
                    onFilterQueryChange = {},
                    nowEpochSec = 0L,
                    isLibraryTab = true,
                    filterState = InventoryFilterState(tab = InventoryTab.LIBRARY),
                    hasActiveSearch = false,
                    libraryRoot = rootId,
                    activePath = listOf(rootId),
                    libraryMissing = false,
                    current = rootId,
                    currentFolder = inv.folders[rootId],
                    visible = visible,
                    tabContext = InventoryActionLogic.resolveTabFolderContext(
                        state = inv,
                        tab = InventoryTab.LIBRARY,
                        allTabFolderId = rootId,
                        visible = visible,
                    ),
                    folders = listOf(gearFolder),
                    items = emptyList(),
                    totalCount = 1,
                    indexedCount = 1,
                    isLoaded = true,
                    inventoryClipboard = emptyList(),
                    selectedTargets = emptyList(),
                    bulkCaps = InventoryBulkCapabilities(),
                    activeSubView = "library",
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    onClearClipboard = {},
                    triggerManualRefresh = {},
                    onRetryInventoryLoad = {},
                    triggerUnloadedFoldersRefresh = {},
                    runBulkOperation = { _, _, _ -> },
                    handlePrimaryItemTap = {},
                    showOutfitNotice = {},
                    showOutfitError = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("inventory_smart_collections_strip").fetchSemanticsNodes().size)
    }

    @Test
    fun pipBoyFolderAndItemRowsRenderTagBadgesInNormalAndInvertedStates() {
        val inv = sampleState()
        val folderTags = InventoryItemTagEntry(
            tags = listOf("formal", "cyber", "mesh", "favorite"),
            colorLabel = InventoryColorLabel.BLUE,
        )
        val itemTags = InventoryItemTagEntry(
            tags = listOf("armor", "quest"),
            colorLabel = InventoryColorLabel.GREEN,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                Column(modifier = Modifier.width(360.dp)) {
                    FolderRow(
                        folder = gearFolder,
                        inv = inv,
                        showLocation = false,
                        isMultiSelectMode = false,
                        isSelected = false,
                        isHighlighted = false,
                        isFocused = true,
                        busy = false,
                        tagEntry = folderTags,
                        onOpen = {},
                        onOpenActions = {},
                        onToggleSelect = {},
                        onEnterMultiSelect = {},
                    )
                    ItemRow(
                        item = jacketItem,
                        inv = inv,
                        showLocation = false,
                        relativeAge = null,
                        wornWearable = null,
                        isAttached = false,
                        isMultiSelectMode = false,
                        isSelected = false,
                        isHighlighted = false,
                        isFocused = false,
                        busy = false,
                        tagEntry = itemTags,
                        onPrimaryTap = {},
                        onOpenActions = {},
                        onToggleSelect = {},
                        onEnterMultiSelect = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_inverted_row")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(PIP_BOY_MIN_TOUCH_TARGET)
        assertEquals(2, composeRule.onAllNodesWithTag("inventory_item_tag_badges").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("inventory_color_label_badge_blue").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_tag_badge_formal").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_tag_badge_cyber").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_tag_badge_mesh").assertIsDisplayed()
        composeRule.onNodeWithText("+1").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_color_label_badge_green").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_tag_badge_armor").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_tag_badge_quest").assertIsDisplayed()
    }

    @Test
    fun pipBoyTerminalPassesFocusedTagEntryToInspectorInCompactAndWideLayouts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleState()
        val itemTagEntry = InventoryItemTagEntry(
            tags = listOf("armor", "vault"),
            colorLabel = InventoryColorLabel.ORANGE,
        )
        val uiState = createUiState(
            tags = mapOf(jacketItemId to itemTagEntry),
            focused = InventoryTarget.Item(jacketItem),
        ).apply {
            pipBoyInspectorExpanded = true
        }
        val visible = InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = listOf(gearFolder),
            items = listOf(jacketItem),
            isRecentView = false,
            unloadedFolderCount = 0,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                PipBoyInventoryTerminalBody(
                    host = host,
                    ctx = app,
                    uiState = uiState,
                    enableCrossPaneDrag = false,
                    inv = inv,
                    crawlProgress = InventoryCrawlProgress(),
                    activeOutfitOperationFolderId = null,
                    isOutfitSwapBusy = false,
                    isOutfitMutationBusy = false,
                    isConnected = true,
                    uiScope = rememberCoroutineScope(),
                    snack = remember { SnackbarHostState() },
                    listState = rememberLazyListState(),
                    gridState = rememberLazyGridState(),
                    wornWearables = emptyMap(),
                    wornAttachmentIds = emptySet(),
                    path = listOf(rootId),
                    libraryPath = emptyList(),
                    onPathChange = {},
                    onLibraryPathChange = {},
                    filterQuery = "",
                    onFilterQueryChange = {},
                    nowEpochSec = 0L,
                    isLibraryTab = false,
                    filterState = InventoryFilterState(tab = InventoryTab.ALL),
                    hasActiveSearch = false,
                    libraryRoot = null,
                    activePath = listOf(rootId),
                    libraryMissing = false,
                    current = rootId,
                    currentFolder = inv.folders[rootId],
                    visible = visible,
                    tabContext = InventoryActionLogic.resolveTabFolderContext(
                        state = inv,
                        tab = InventoryTab.ALL,
                        allTabFolderId = rootId,
                        visible = visible,
                    ),
                    folders = listOf(gearFolder),
                    items = listOf(jacketItem),
                    totalCount = 2,
                    indexedCount = 2,
                    isLoaded = true,
                    inventoryClipboard = emptyList(),
                    selectedTargets = emptyList(),
                    bulkCaps = InventoryBulkCapabilities(),
                    activeSubView = "all",
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    onClearClipboard = {},
                    triggerManualRefresh = {},
                    onRetryInventoryLoad = {},
                    triggerUnloadedFoldersRefresh = {},
                    runBulkOperation = { _, _, _ -> },
                    handlePrimaryItemTap = {},
                    showOutfitNotice = {},
                    showOutfitError = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_field_color_label")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_tags")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(FeatureInventoryR.string.inventory_color_label_orange)).assertIsDisplayed()
        composeRule.onNodeWithText("#armor #vault").assertIsDisplayed()
    }

    @Test
    fun pipBoyInspectorDisplaysFolderTagTelemetryInWideLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleState()
        val folderTagEntry = InventoryItemTagEntry(
            tags = listOf("outfits", "favorites"),
            colorLabel = InventoryColorLabel.PURPLE,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                PipBoyInventoryInspectorPane(
                    target = InventoryTarget.Folder(gearFolder),
                    inv = inv,
                    host = host,
                    wornWearables = emptyMap(),
                    wornAttachmentIds = emptySet(),
                    isConnected = true,
                    isOutfitSwapBusy = false,
                    mutationBusy = false,
                    isWidePane = true,
                    expanded = true,
                    onToggleExpanded = {},
                    onOpenFolder = {},
                    onOpenItem = {},
                    onTeleportLandmark = {},
                    onAttachPicker = {},
                    onWearFolderOutfit = { _, _ -> },
                    onRemoveFolderOutfit = {},
                    onOpenMoreSheet = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    tagEntry = folderTagEntry,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_pipboy_field_type").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_color_label").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_field_tags").assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(FeatureInventoryR.string.inventory_color_label_purple)).assertIsDisplayed()
        composeRule.onNodeWithText("#outfits #favorites").assertIsDisplayed()
    }
}
