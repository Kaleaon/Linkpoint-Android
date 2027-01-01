package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.MarketplaceMerchantStatus
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirPlaceResult
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.GroupBanListState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingPlaceholder
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.SkeletonTree
import app.linkpoint.viewer.ui.components.StatePrimitivesDefaults
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class SkeletonLoadingStatesComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        val current = field.get(session)
        if (current is MutableStateFlow<*>) {
            (current as MutableStateFlow<Any?>).value = value
        } else {
            field.set(session, value)
        }
    }

    @Test
    fun skeletonPrimitivesReserveMinHeightExposePoliteLiveRegionAndHonorReducedMotion() {
        assertEquals(listOf(0, 0, 1, 1, 2, 0, 1), StatePrimitivesDefaults.SKELETON_TREE_DEPTH_PATTERN)
        assertEquals(7, StatePrimitivesDefaults.SKELETON_TREE_DEFAULT_ROWS)
        assertEquals(320.dp, StatePrimitivesDefaults.MIN_SKELETON_HEIGHT)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        SkeletonTree(contentDescription = "Loading folders")
                        SkeletonCardList(contentDescription = "Loading results")
                        SkeletonDetail(contentDescription = "Loading details")
                    }
                }
            }
        }

        val politeLiveRegion = SemanticsMatcher.expectValue(
            SemanticsProperties.LiveRegion,
            LiveRegionMode.Polite,
        )

        val _ = composeRule.onNodeWithTag("skeleton_tree")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(320.dp)
            .assert(politeLiveRegion)
        repeat(7) { index ->
            val _ = composeRule.onNodeWithTag("skeleton_tree_row_$index", useUnmergedTree = true).assertExists()
        }

        val _ = composeRule.onNodeWithTag("skeleton_card_list")
            .assertExists()
            .assertHeightIsAtLeast(320.dp)
            .assert(politeLiveRegion)

        val _ = composeRule.onNodeWithTag("skeleton_detail")
            .assertExists()
            .assertHeightIsAtLeast(320.dp)
            .assert(politeLiveRegion)
    }

    @Test
    fun linkpointAsyncStateContainerDefaultsBlockToSkeletonCardListSupportsPlaceholdersAndPreservesInlineSpinner() {
        var blockState by mutableStateOf<AsyncLoadState<String>>(AsyncLoadState.Loading("Loading list…"))
        var detailState by mutableStateOf<AsyncLoadState<String>>(AsyncLoadState.Loading("Loading profile…"))
        var treeState by mutableStateOf<AsyncLoadState<String>>(AsyncLoadState.Loading("Loading folders…"))
        var inlineState by mutableStateOf<AsyncLoadState<String>>(AsyncLoadState.Loading("Syncing…"))

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        LinkpointAsyncStateContainer(
                            state = blockState,
                            testTagPrefix = "demo_block",
                        ) { loaded ->
                            Text(loaded, modifier = Modifier.testTag("demo_block_loaded"))
                        }
                        LinkpointAsyncStateContainer(
                            state = detailState,
                            loadingPlaceholder = LinkpointLoadingPlaceholder.Detail,
                            testTagPrefix = "demo_detail",
                        ) { loaded ->
                            Text(loaded, modifier = Modifier.testTag("demo_detail_loaded"))
                        }
                        LinkpointAsyncStateContainer(
                            state = treeState,
                            loadingPlaceholder = LinkpointLoadingPlaceholder.Tree,
                            testTagPrefix = "demo_tree",
                        ) { loaded ->
                            Text(loaded, modifier = Modifier.testTag("demo_tree_loaded"))
                        }
                        LinkpointAsyncStateContainer(
                            state = inlineState,
                            loadingLayout = LinkpointLoadingLayout.Inline,
                            testTagPrefix = "demo_inline",
                        ) { loaded ->
                            Text(loaded, modifier = Modifier.testTag("demo_inline_loaded"))
                        }
                    }
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val _ = composeRule.onNodeWithTag("demo_block_loading").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skeleton_card_list").assertExists()
        val _ = composeRule.onNodeWithTag("demo_detail_loading").assertExists()
        val _ = composeRule.onNodeWithTag("skeleton_detail").assertExists()
        val _ = composeRule.onNodeWithTag("demo_tree_loading").assertExists()
        val _ = composeRule.onNodeWithTag("skeleton_tree").assertExists()
        val _ = composeRule.onNodeWithTag("demo_inline_loading").assertExists()

        composeRule.runOnUiThread {
            blockState = AsyncLoadState.Loaded("Loaded list")
            detailState = AsyncLoadState.Loaded("Loaded detail")
            treeState = AsyncLoadState.Loaded("Loaded tree")
            inlineState = AsyncLoadState.Loaded("Synced")
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skeleton_card_list").assertDoesNotExist()
        composeRule.onNodeWithTag("skeleton_detail").assertDoesNotExist()
        composeRule.onNodeWithTag("skeleton_tree").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("demo_block_loaded").assertExists()
        val _ = composeRule.onNodeWithTag("demo_detail_loaded").assertExists()
        val _ = composeRule.onNodeWithTag("demo_tree_loaded").assertExists()
        val _ = composeRule.onNodeWithTag("demo_inline_loaded").assertExists()
    }

    @Test
    fun migratedGroupAndLandExperiencesRenderSkeletonsWhileAoImportPreservesCompactSpinner() {
        val groupId = UUID.randomUUID()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        AoNotecardImportStatus(
                            importingNotecard = true,
                            importError = null,
                        )
                        LazyColumn(modifier = Modifier.weight(1f)) {
                            groupBansTabContent(
                                banListState = GroupBanListState(
                                    groupId = groupId,
                                    entries = emptyList(),
                                    loading = true,
                                    error = null,
                                ),
                                canBanAccess = true,
                                knownNames = emptyMap(),
                                actionError = null,
                                onAddBan = {},
                                onUnban = {},
                                onRefresh = {},
                            )
                        }
                    }
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val _ = composeRule.onNodeWithTag("ao_notecard_importing").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skeleton_card_list").assertIsDisplayed()
    }

    @Test
    fun aoNotecardImportSpinnerDoesNotRenderFullPanelSkeleton() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    AoNotecardImportStatus(
                        importingNotecard = true,
                        importError = null,
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val _ = composeRule.onNodeWithTag("ao_notecard_importing").assertIsDisplayed()
        composeRule.onNodeWithTag("skeleton_card_list").assertDoesNotExist()
        composeRule.onNodeWithTag("skeleton_detail").assertDoesNotExist()
        composeRule.onNodeWithTag("skeleton_tree").assertDoesNotExist()
    }

    @Test
    fun inventoryContentListSectionRendersSkeletonTreeWhileLoadingAndReplacesWhenDataArrives() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val sampleFolder = InventoryFolder(folderId, rootId, "Outfits", 47, 1)

        var isLoading by mutableStateOf(true)
        var folders by mutableStateOf<List<InventoryFolder>>(emptyList())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    val uiState = remember {
                        InventoryUiState(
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
                    }
                    uiState.loading = isLoading
                    val listState = rememberLazyListState()
                    val gridState = rememberLazyGridState()
                    val inv = InventoryState(
                        rootId = rootId,
                        folders = buildMap {
                            put(rootId, InventoryFolder(rootId, null, "My Inventory", 8, 1))
                            folders.forEach { put(it.id, it) }
                        },
                    )
                    Column(modifier = Modifier.fillMaxSize()) {
                        InventoryContentListSection(
                            host = host,
                            uiState = uiState,
                            enableCrossPaneDrag = false,
                            inv = inv,
                            wornWearables = emptyMap(),
                            wornAttachmentIds = emptySet(),
                            isOutfitMutationBusy = false,
                            listState = listState,
                            gridState = gridState,
                            path = listOf(rootId),
                            libraryPath = emptyList(),
                            onPathChange = {},
                            onLibraryPathChange = {},
                            filterQuery = "",
                            onFilterQueryChange = {},
                            nowEpochSec = 0L,
                            isLibraryTab = false,
                            filterState = InventoryFilterState(),
                            libraryRoot = null,
                            clearActiveSelection = {},
                            clearSearchAndFilters = {},
                            onRetryInventoryLoad = {},
                            selectedTargets = emptyList(),
                            bulkCaps = InventoryBulkCapabilities(),
                            runBulkOperation = { _, _, _ -> },
                            visible = InventoryVisibleEntries(
                                isGlobalSearch = false,
                                folders = folders,
                                items = emptyList(),
                            ),
                            folders = folders,
                            items = emptyList(),
                            handlePrimaryItemTap = {},
                            leadingHeaderItems = listOf(
                                InventoryScrollHeaderItem(key = "test_header") {
                                    Text("Header Banner", modifier = Modifier.testTag("inventory_test_header"))
                                },
                            ),
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_test_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skeleton_tree").assertIsDisplayed()

        composeRule.runOnUiThread {
            isLoading = false
            folders = listOf(sampleFolder)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("skeleton_tree").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("Outfits").assertIsDisplayed()
    }

    @Test
    fun gridSearchScreenRendersSkeletonCardListAcrossAllSixTabsAndReplacesWithResults() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialSearch = host.session.gridSearch.value
        val initialSubView = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_SEARCH]

        try {
            val tabSpecs = listOf(
                Triple(GridSearchTab.PLACES, "places", "grid_search_places"),
                Triple(GridSearchTab.LAND_SALES, "land_sales", "grid_search_land_sales"),
                Triple(GridSearchTab.PEOPLE, "people", "grid_search_people"),
                Triple(GridSearchTab.EVENTS, "events", "grid_search_events"),
                Triple(GridSearchTab.GROUPS, "groups", "grid_search_groups"),
                Triple(GridSearchTab.CLASSIFIEDS, "classifieds", "grid_search_classifieds"),
            )

            host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
            setSessionField(
                host.session,
                "_gridSearch",
                GridSearchState(
                    tab = GridSearchTab.PLACES,
                    query = "sandbox",
                    searching = true,
                    hasSearched = true,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                        GridSearchScreen(host = host)
                    }
                }
            }

            for ((tab, subViewId, prefix) in tabSpecs) {
                composeRule.runOnUiThread {
                    host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, subViewId)
                    setSessionField(
                        host.session,
                        "_gridSearch",
                        GridSearchState(
                            tab = tab,
                            query = "sandbox",
                            searching = true,
                            hasSearched = true,
                        ),
                    )
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("${prefix}_loading").assertExists()
                val _ = composeRule.onNodeWithTag("skeleton_card_list").assertExists()
            }

            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
                setSessionField(
                    host.session,
                    "_gridSearch",
                    GridSearchState(
                        tab = GridSearchTab.PLACES,
                        query = "sandbox",
                        searching = false,
                        hasSearched = true,
                        places = listOf(
                            DirPlaceResult(
                                parcelId = UUID.randomUUID(),
                                name = "Sandbox Plaza",
                                forSale = false,
                                auction = false,
                                dwell = 12.5f,
                            ),
                        ),
                    ),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("skeleton_card_list").assertDoesNotExist()
            val _ = composeRule.onNodeWithText("Sandbox Plaza").assertExists()
        } finally {
            if (initialSubView != null) {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, initialSubView)
            }
            setSessionField(host.session, "_gridSearch", initialSearch)
        }
    }

    @Test
    fun marketplaceListingsViewRendersSkeletonCardListWhileLoadingAndReplacesWithListings() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialMarketplace = host.session.marketplaceListings.value
        val initialInventory = host.session.inventory.value

        val rootId = UUID.randomUUID()
        val mktRootId = UUID.randomUUID()
        val listingFolderId = UUID.randomUUID()
        val versionFolderId = UUID.randomUUID()

        try {
            setSessionField(host.session, "_inventory", InventoryState(rootId = rootId))
            setSessionField(
                host.session,
                "_marketplaceListings",
                MarketplaceListingsState(
                    merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                    isLoading = true,
                    listings = emptyList(),
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                        val snack = remember { SnackbarHostState() }
                        val scope = rememberCoroutineScope()
                        MarketplaceListingsView(
                            host = host,
                            inv = host.session.inventory.value,
                            isConnected = false,
                            searchQuery = "",
                            onSearchQueryChange = {},
                            uiScope = scope,
                            snack = snack,
                            onOpenWebUrl = {},
                        )
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("marketplace_loading_indicator").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("skeleton_card_list").assertIsDisplayed()

            val loadedInv = InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                    listingFolderId to InventoryFolder(listingFolderId, mktRootId, "Aurora Wings", -1, 1),
                    versionFolderId to InventoryFolder(versionFolderId, listingFolderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
                ),
                loaded = setOf(rootId, mktRootId, listingFolderId, versionFolderId),
            )
            composeRule.runOnUiThread {
                setSessionField(host.session, "_inventory", loadedInv)
                setSessionField(
                    host.session,
                    "_marketplaceListings",
                    MarketplaceListingsState(
                        merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                        isLoading = false,
                        listings = listOf(
                            MarketplaceListing(
                                listingId = 42001,
                                listingUuid = listingFolderId,
                                versionFolderUuid = versionFolderId,
                                isListed = true,
                                editUrl = "https://marketplace.secondlife.com/merchants/store/products/42001/edit",
                                countOnHand = null,
                                title = "Aurora Wings",
                            ),
                        ),
                    ),
                )
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("skeleton_card_list").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("marketplace_listings_list").assertIsDisplayed()
        } finally {
            setSessionField(host.session, "_marketplaceListings", initialMarketplace)
            setSessionField(host.session, "_inventory", initialInventory)
        }
    }

    @Test
    fun nonWorldDetailSidePaneRendersSkeletonDetailWhileHydratingAndReplacesWithDetail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialInventory = host.session.inventory.value
        val initialConnState = host.session.state.value

        val rootId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val selectionState = NonWorldSplitSelectionState()
        var currentDestination by mutableStateOf(NavDestination.INVENTORY)

        try {
            val loadedInventory = InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    outfitId to InventoryFolder(outfitId, rootId, "Cyberpunk Streetwear", 47, 1),
                ),
                items = mapOf(
                    rootId to listOf(
                        InventoryItem(
                            id = itemId,
                            parentId = rootId,
                            name = "Neon Visor",
                            assetType = 6,
                            invType = 6,
                            description = "Glowing visor",
                            assetId = UUID.randomUUID(),
                        ),
                    ),
                ),
                loaded = setOf(rootId),
            )
            setSessionField(host.session, "_inventory", loadedInventory)
            setSessionField(host.session, "_state", ConnectionState.CONNECTED)
            selectionState.selectInventoryItemId(itemId)
            selectionState.updateDetailHydrating(true)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                        NonWorldDetailSidePane(
                            host = host,
                            destination = currentDestination,
                            selectionState = selectionState,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            // Explicit hydration flag shows SkeletonDetail in NonWorldDetailSidePane
            val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("skeleton_detail").assertIsDisplayed()

            // Completing hydration replaces SkeletonDetail with hydrated inventory item detail
            composeRule.runOnUiThread {
                selectionState.updateDetailHydrating(false)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("skeleton_detail").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("detail_inspector_inventory").assertExists()
            val _ = composeRule.onNodeWithText("Neon Visor").assertExists()

            // Selecting an unloaded outfit folder while connected keeps the outfit card and actions visible
            // instead of hiding them behind a full-pane SkeletonDetail.
            composeRule.runOnUiThread {
                currentDestination = NavDestination.OUTFITS
                selectionState.selectOutfitFolder(outfitId)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_outfits").assertExists()
            val _ = composeRule.onNodeWithTag("detail_outfit_name").assertExists()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_wear").assertExists()

            // Once the outfit folder finishes loading, any inline hydration/error state is cleared
            composeRule.runOnUiThread {
                setSessionField(
                    host.session,
                    "_inventory",
                    loadedInventory.copy(loaded = setOf(rootId, outfitId)),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("skeleton_detail").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_outfit_retry").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("detail_outfit_name").assertExists()
        } finally {
            setSessionField(host.session, "_inventory", initialInventory)
            setSessionField(host.session, "_state", initialConnState)
        }
    }

    @Test
    fun brutalistSkeletonPrimitivesRenderOpaqueFillsAndOneDpBordersUnderReducedMotion() {
        var capturedScheme: ColorScheme? = null
        var capturedProfile: ChromeProfile? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
            ) {
                capturedScheme = MaterialTheme.colorScheme
                capturedProfile = LocalLinkpointLook.current.chromeProfile
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        SkeletonCardList(count = 1, contentDescription = "Loading results")
                        SkeletonTree(rows = 2, contentDescription = "Loading folders")
                        SkeletonDetail(contentDescription = "Loading details")
                    }
                }
            }
        }

        assertEquals(ChromeProfile.BRUTALIST, capturedProfile)
        val cs = requireNotNull(capturedScheme)
        val expectedStaticFill = cs.surfaceContainerHighest.copy(alpha = 1f)
        val expectedMinPlaceholders = mapOf(
            "skeleton_card_list" to 3,
            "skeleton_tree" to 6,
            "skeleton_detail" to 5,
        )

        for ((tag, minPlaceholderCount) in expectedMinPlaceholders) {
            val layoutInfo = composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo
            val bgColors = extractSubtreeBackgroundColors(layoutInfo)
            val borderWidths = extractSubtreeBorderWidthsDp(layoutInfo)
            assertTrue("$tag must paint background colors, got $bgColors", bgColors.isNotEmpty())
            assertTrue(
                "$tag must not paint any translucent fills in Brutalist mode, got $bgColors",
                bgColors.all { it.alpha == 1f },
            )
            val staticPlaceholderCount = bgColors.count { it == expectedStaticFill }
            assertTrue(
                "$tag must render at least $minPlaceholderCount opaque surfaceContainerHighest placeholders, got $staticPlaceholderCount ($bgColors)",
                staticPlaceholderCount >= minPlaceholderCount,
            )
            val oneDpBorders = borderWidths.count { it == 1.dp }
            assertTrue(
                "$tag must render 1.dp sharp borders on all $minPlaceholderCount Brutalist placeholders, got $oneDpBorders ($borderWidths)",
                oneDpBorders >= minPlaceholderCount,
            )
        }
    }

    @Test
    fun brutalistSkeletonPrimitivesStepDiscretelyBetweenOpaqueTonesWhenAnimated() {
        var capturedScheme: ColorScheme? = null
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
            ) {
                capturedScheme = MaterialTheme.colorScheme
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides true) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        SkeletonCardList(count = 1, contentDescription = "Loading results")
                        SkeletonTree(rows = 2, contentDescription = "Loading folders")
                        SkeletonDetail(contentDescription = "Loading details")
                    }
                }
            }
        }

        val cs = requireNotNull(capturedScheme)
        val highOpaque = cs.surfaceContainerHigh.copy(alpha = 1f)
        val highestOpaque = cs.surfaceContainerHighest.copy(alpha = 1f)
        val tags = listOf("skeleton_card_list", "skeleton_tree", "skeleton_detail")

        // Frame 0: shimmerAlpha starts at SHIMMER_MIN_ALPHA (0.32f < 0.55f) -> discrete step surfaceContainerHigh
        composeRule.mainClock.advanceTimeByFrame()
        for (tag in tags) {
            val layoutInfo = composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo
            val bgColors = extractSubtreeBackgroundColors(layoutInfo)
            val borderWidths = extractSubtreeBorderWidthsDp(layoutInfo)
            assertTrue(
                "$tag frame 0 must keep all fills opaque in Brutalist mode, got $bgColors",
                bgColors.all { it.alpha == 1f },
            )
            assertTrue(
                "$tag frame 0 must step to opaque surfaceContainerHigh ($highOpaque), got $bgColors",
                highOpaque in bgColors,
            )
            assertTrue(
                "$tag frame 0 must render 1.dp borders, got $borderWidths",
                1.dp in borderWidths,
            )
        }

        // Advance past midpoint into upper half of SHIMMER_DURATION_MS -> discrete step surfaceContainerHighest
        composeRule.mainClock.advanceTimeBy(StatePrimitivesDefaults.SHIMMER_DURATION_MS.toLong() * 3L / 4L)
        composeRule.mainClock.advanceTimeByFrame()
        for (tag in tags) {
            val layoutInfo = composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo
            val bgColors = extractSubtreeBackgroundColors(layoutInfo)
            assertTrue(
                "$tag upper-half frame must keep all fills opaque in Brutalist mode, got $bgColors",
                bgColors.all { it.alpha == 1f },
            )
            assertTrue(
                "$tag upper-half frame must step to opaque surfaceContainerHighest ($highestOpaque), got $bgColors",
                highestOpaque in bgColors,
            )
        }
    }

    @Test
    fun nonBrutalistSkeletonPrimitivesPreserveTranslucentShimmerAndPoliteLiveRegion() {
        var capturedProfile: ChromeProfile? = null
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
            ) {
                capturedProfile = LocalLinkpointLook.current.chromeProfile
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        SkeletonCardList(count = 1, contentDescription = "Loading results")
                        SkeletonTree(rows = 2, contentDescription = "Loading folders")
                        SkeletonDetail(contentDescription = "Loading details")
                    }
                }
            }
        }

        assertNotNull(capturedProfile)
        assertTrue(capturedProfile != ChromeProfile.BRUTALIST)
        val politeLiveRegion = SemanticsMatcher.expectValue(
            SemanticsProperties.LiveRegion,
            LiveRegionMode.Polite,
        )

        for (tag in listOf("skeleton_card_list", "skeleton_tree", "skeleton_detail")) {
            val node = composeRule.onNodeWithTag(tag).assert(politeLiveRegion)
            val bgColors = extractSubtreeBackgroundColors(node.fetchSemanticsNode().layoutInfo)
            val translucentCount = bgColors.count { it.alpha in 0.01f..0.99f }
            assertTrue(
                "Non-Brutalist $tag must preserve translucent shimmer placeholders, got $bgColors",
                translucentCount >= 3,
            )
        }
    }

    private fun extractSubtreeBackgroundColors(rootLayoutInfo: LayoutInfo): List<Color> {
        val colors = mutableListOf<Color>()
        walkLayoutTree(rootLayoutInfo) { current ->
            for (info in current.getModifierInfo()) {
                val modifier = info.modifier
                if (modifier.javaClass.simpleName != "BackgroundElement") continue
                val colorField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                    .mapNotNull { cls -> runCatching { cls.getDeclaredField("color") }.getOrNull() }
                    .firstOrNull()
                val color = colorField?.let { field ->
                    field.isAccessible = true
                    when (val raw = field.get(modifier)) {
                        is Color -> raw
                        is Long -> Color(raw.toULong())
                        else -> null
                    }
                }
                if (color != null) {
                    colors.add(color)
                }
            }
        }
        return colors
    }

    private fun extractSubtreeBorderWidthsDp(rootLayoutInfo: LayoutInfo): List<Dp> {
        val widths = mutableListOf<Dp>()
        walkLayoutTree(rootLayoutInfo) { current ->
            for (info in current.getModifierInfo()) {
                val modifier = info.modifier
                if (!modifier.javaClass.name.contains("BorderModifier")) continue
                val widthField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                    .mapNotNull { cls -> runCatching { cls.getDeclaredField("width") }.getOrNull() }
                    .firstOrNull()
                val widthDp = widthField?.let { field ->
                    field.isAccessible = true
                    when (val value = field.get(modifier)) {
                        is Dp -> value
                        is Float -> value.dp
                        else -> null
                    }
                }
                if (widthDp != null) {
                    widths.add(widthDp)
                }
            }
        }
        return widths
    }

    private fun walkLayoutTree(
        rootLayoutInfo: LayoutInfo,
        visitor: (LayoutInfo) -> Unit,
    ) {
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            visitor(current)
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.let { runCatching { it.invoke(current) as? List<*> }.getOrNull() }.orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
    }
}
