package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.MarketplaceMerchantStatus
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirPlaceResult
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.SkeletonTree
import app.linkpoint.viewer.ui.components.StatePrimitivesDefaults
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class SkeletonLoadingStatesComposeRobolectricTest {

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
    fun linkpointAsyncStateContainerSupportsCustomSkeletonSlotAndPreservesDefaultSpinner() {
        var state by mutableStateOf<AsyncLoadState<String>>(AsyncLoadState.Loading("Searching…"))
        var defaultState by mutableStateOf<AsyncLoadState<String>>(AsyncLoadState.Loading("Connecting…"))

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        LinkpointAsyncStateContainer(
                            state = state,
                            loadingContent = { label -> SkeletonCardList(contentDescription = label) },
                            testTagPrefix = "demo_async",
                        ) { loaded ->
                            Text(loaded, modifier = Modifier.testTag("demo_async_loaded"))
                        }
                        LinkpointAsyncStateContainer(
                            state = defaultState,
                            testTagPrefix = "demo_default",
                        ) { loaded ->
                            Text(loaded, modifier = Modifier.testTag("demo_default_loaded"))
                        }
                    }
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val _ = composeRule.onNodeWithTag("demo_async_loading").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skeleton_card_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("demo_default_loading").assertIsDisplayed()

        composeRule.runOnUiThread {
            state = AsyncLoadState.Loaded("Loaded item")
            defaultState = AsyncLoadState.Loaded("Connected")
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skeleton_card_list").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("demo_async_loaded").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("demo_default_loaded").assertIsDisplayed()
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
}
