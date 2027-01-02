package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.LCARS_PANEL_SPINE_TAG
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.THEMED_SHEET_LCARS_DRAG_HANDLE_TAG
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose UI tests verifying the full-bleed portrait map HUD overlays,
 * non-overlapping adaptive zoom stack on short viewports (300dp and 360dp height), floating search
 * suggestions + IME submit, persistent Teleport + Bookmark footer, conditional directional pan
 * bar, and unified single-canvas MINI mode overlays.
 */
@RunWith(RobolectricTestRunner::class)
class MapPortraitFullBleedComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun configureViewportQualifiers() {
        RuntimeEnvironment.setQualifiers("+xhdpi")
    }

    private fun assertPortraitHudFitsWithoutOverlap(
        viewportWidth: Dp,
        viewportHeight: Dp,
    ) {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
            ) {
                Column(
                    modifier = Modifier
                        .size(width = viewportWidth, height = viewportHeight)
                        .testTag("portrait_root"),
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("world_map_canvas"),
                    ) {
                        val zoomLayout = MapScreenAccessibility.resolveZoomStackLayout(
                            availableCanvasHeightDp = maxHeight.value,
                            reservedBottomDp = 68f,
                        )
                        val searchEndInset = when (zoomLayout) {
                            MapScreenAccessibility.MapZoomStackLayout.VERTICAL -> 64.dp
                            MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 -> 112.dp
                            MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL -> 8.dp
                        }
                        val searchTopInset = when (zoomLayout) {
                            MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL -> 62.dp
                            else -> 8.dp
                        }
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .fillMaxWidth()
                                .padding(top = searchTopInset, start = 8.dp, end = searchEndInset),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            WorldMapFloatingSearchBar(
                                destination = "Ahern",
                                onDestinationChange = {},
                                parsedDestination = SlurlParser.parse("Ahern"),
                                isConnected = true,
                                isSearching = false,
                                onFind = {},
                                onImeSearch = {},
                            )
                        }
                        WorldMapAdaptiveZoomStack(
                            layout = zoomLayout,
                            showControlsSheet = false,
                            onZoomIn = {},
                            onZoomOut = {},
                            onRecenter = {},
                            onOpenControls = {},
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp),
                        )
                    }
                    MapPortraitActionFooter(
                        isConnected = true,
                        canTeleport = true,
                        onTeleport = {},
                        onBookmark = {},
                    )
                }
            }
        }

        val canvasBounds = composeRule.onNodeWithTag("world_map_canvas").getUnclippedBoundsInRoot()
        val searchBounds = composeRule.onNodeWithTag("map_floating_search_bar").getUnclippedBoundsInRoot()
        val zoomBounds = composeRule.onNodeWithTag("map_zoom_stack").getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("map_portrait_footer").getUnclippedBoundsInRoot()
        val teleportBounds = composeRule.onNodeWithTag("map_teleport_button").getUnclippedBoundsInRoot()
        val bookmarkBounds = composeRule.onNodeWithTag("map_create_landmark_button").getUnclippedBoundsInRoot()

        // Canvas fills all space above the pinned footer
        assertTrue(
            "Canvas (${canvasBounds.height}) must fill height above footer (${footerBounds.height})",
            canvasBounds.bottom <= footerBounds.top + 0.5.dp,
        )
        // Floating search bar sits clear of the top-right zoom stack
        assertTrue(
            "Search right (${searchBounds.right}) must not overlap zoom stack left (${zoomBounds.left})",
            searchBounds.right <= zoomBounds.left + 0.5.dp || searchBounds.top >= zoomBounds.bottom - 0.5.dp,
        )
        // Zoom stack stays strictly within canvas vertical and horizontal bounds
        assertTrue(
            "Zoom stack bottom (${zoomBounds.bottom}) must fit within canvas (${canvasBounds.bottom})",
            zoomBounds.bottom <= canvasBounds.bottom + 0.5.dp,
        )
        assertTrue(
            "Zoom stack right (${zoomBounds.right}) must fit within viewport ($viewportWidth)",
            zoomBounds.right <= viewportWidth + 0.5.dp,
        )
        // All interactive targets preserve 48dp minimum touch targets
        for (tag in listOf("map_zoom_in", "map_zoom_out", "map_recenter", "map_controls_button", "map_find_button")) {
            val b = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("$tag width (${b.width}) must be >= 48.dp", b.width >= 48.dp)
            assertTrue("$tag height (${b.height}) must be >= 48.dp", b.height >= 48.dp)
        }
        assertTrue("Teleport button height (${teleportBounds.height}) must be >= 48.dp", teleportBounds.height >= 48.dp)
        assertTrue("Bookmark button height (${bookmarkBounds.height}) must be >= 48.dp", bookmarkBounds.height >= 48.dp)
        assertTrue("Footer bottom (${footerBounds.bottom}) must fit within $viewportHeight", footerBounds.bottom <= viewportHeight + 0.5.dp)
    }

    @Test
    fun shortPortrait300DpFitsFloatingSearchAdaptiveZoomAndPinnedFooterWithoutOverlap() {
        assertPortraitHudFitsWithoutOverlap(viewportWidth = 400.dp, viewportHeight = 300.dp)
    }

    @Test
    fun compactPortrait360DpFitsFloatingSearchAdaptiveZoomAndPinnedFooterWithoutOverlap() {
        assertPortraitHudFitsWithoutOverlap(viewportWidth = 400.dp, viewportHeight = 360.dp)
    }

    @Test
    fun floatingSearchSuggestionsSelectRegionOnTapAndImeSubmit() {
        val sampleResults = listOf(
            MapBlockInfo(1000, 1000, "Ahern", access = 13, regionFlags = 0L, waterHeight = 20, agents = 5, mapImageId = Messages.NULL_UUID),
            MapBlockInfo(1001, 1000, "Morris", access = 21, regionFlags = 0L, waterHeight = 20, agents = 2, mapImageId = Messages.NULL_UUID),
        )
        var query by mutableStateOf("")
        var selectedRegion: String? = null
        var imeSubmittedCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    WorldMapFloatingSearchBar(
                        destination = query,
                        onDestinationChange = { query = it },
                        parsedDestination = SlurlParser.parse(query),
                        isConnected = true,
                        isSearching = false,
                        onFind = {},
                        onImeSearch = { imeSubmittedCount++ },
                    )
                    WorldMapFloatingSearchResultsOverlay(
                        isSearching = false,
                        searchError = null,
                        searchResults = if (query.isNotBlank()) sampleResults else emptyList(),
                        lastSearchQuery = query.takeIf { it.isNotBlank() },
                        selectedTarget = null,
                        onSelectResult = { block ->
                            selectedRegion = block.name
                            query = "${block.name}/128/128/30"
                        },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("map_destination_input").performTextInput("Ah")
        val _ = composeRule.onNodeWithTag("map_search_results_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_search_result_1001_1000").performClick()
        assertEquals("Morris", selectedRegion)

        composeRule.onNodeWithTag("map_destination_input").performImeAction()
        assertEquals(1, imeSubmittedCount)
    }

    @Test
    fun directionalPanBarPreserves48DpTargetsAndFiresCallbacks() {
        var west = 0
        var north = 0
        var south = 0
        var east = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
            ) {
                WorldMapDirectionalPanBar(
                    onPanWest = { west++ },
                    onPanNorth = { north++ },
                    onPanSouth = { south++ },
                    onPanEast = { east++ },
                )
            }
        }

        for (tag in listOf("map_pan_west", "map_pan_north", "map_pan_south", "map_pan_east")) {
            val b = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("$tag width (${b.width}) must be >= 48.dp", b.width >= 48.dp)
            assertTrue("$tag height (${b.height}) must be >= 48.dp", b.height >= 48.dp)
            val _ = composeRule.onNodeWithTag(tag).performClick()
        }
        assertEquals(1, west)
        assertEquals(1, north)
        assertEquals(1, south)
        assertEquals(1, east)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun miniMapReusesPrimaryCanvasWithFloatingReadoutStatusChipAndSharedFooter() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        host.session.cancelTeleportSession()
        host.setRlvaEnabled(false)
        val stateField = host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        (stateField.get(host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
        val regionField = host.session.javaClass.getDeclaredField("_region").apply { isAccessible = true }
        (regionField.get(host.session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Ahern",
            access = 13,
            handle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "mini")

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.TERMINAL,
                ) {
                    Box(modifier = Modifier.size(width = 390.dp, height = 720.dp)) {
                        MapScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("map_mini_view").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_map_canvas").assertIsDisplayed()
        composeRule.onNodeWithTag("map_mini_canvas").assertDoesNotExist()
        // Region tile status badges are hidden in MINI mode.
        composeRule.onNodeWithTag("map_tile_status_1000_1000").assertDoesNotExist()

        val searchBounds = composeRule.onNodeWithTag("map_floating_search_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val readoutBounds = composeRule.onNodeWithTag("map_mini_readout")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val zoomBounds = composeRule.onNodeWithTag("map_zoom_stack")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val statusBounds = composeRule.onNodeWithTag("map_mini_status_chip")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("map_portrait_footer")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "MapMiniReadout (${readoutBounds.top}) must float below search bar (${searchBounds.bottom})",
            readoutBounds.top >= searchBounds.bottom - 1.dp,
        )
        assertTrue(
            "MapMiniReadout (${readoutBounds.right}) must stay clear of top-right zoom stack (${zoomBounds.left})",
            readoutBounds.right <= zoomBounds.left + 1.dp,
        )
        assertTrue(
            "Bottom-left status chip (${statusBounds.bottom}) must stay above portrait action footer (${footerBounds.top})",
            statusBounds.bottom <= footerBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("map_teleport_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_create_landmark_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_bookmark_name_input").assertIsDisplayed()
    }

    @Test
    fun inspectorPeekHandleMeets48DpTargetAndTogglesExpandedState() {
        val region = RegionInfo(
            name = "Ahern",
            access = 13,
            handle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
        )
        val agentPos = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 30f))
        var expanded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
            ) {
                MapInspectorPeekHandle(
                    headerTitle = "Ahern",
                    selectedTarget = null,
                    region = region,
                    agentPositionFlow = agentPos,
                    resolvedX = 128f,
                    resolvedY = 128f,
                    resolvedZ = 30f,
                    isExpanded = expanded,
                    onExpandedChange = { expanded = it },
                )
            }
        }

        val handleBounds = composeRule.onNodeWithTag("map_inspector_handle").getUnclippedBoundsInRoot()
        assertTrue(
            "Inspector peek handle height (${handleBounds.height}) must be >= 48.dp",
            handleBounds.height >= 48.dp,
        )
        assertEquals(false, expanded)
        val _ = composeRule.onNodeWithTag("map_inspector_handle").performClick()
        assertEquals(true, expanded)
        val _ = composeRule.onNodeWithTag("map_inspector_handle").performClick()
        assertEquals(false, expanded)
    }

    @Test
    fun mapSearchResultRowSupportsOverlayAndInspectorLayoutParameters() {
        val overlayBlock = MapBlockInfo(
            x = 1000,
            y = 1000,
            name = "Ahern",
            access = 13,
            regionFlags = 0L,
            waterHeight = 20,
            agents = 5,
            mapImageId = Messages.NULL_UUID,
        )
        val inspectorBlock = MapBlockInfo(
            x = 1001,
            y = 1000,
            name = "Morris",
            access = 21,
            regionFlags = 0L,
            waterHeight = 20,
            agents = 2,
            mapImageId = Messages.NULL_UUID,
        )
        var selectedName by mutableStateOf(overlayBlock.name)
        val clicked = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("map_search_rows_container"),
                ) {
                    MapSearchResultRow(
                        block = overlayBlock,
                        isSelected = selectedName == overlayBlock.name,
                        minHeight = 48.dp,
                        trailingSpacing = 8.dp,
                        showDivider = true,
                        onClick = {
                            clicked += overlayBlock.name
                            selectedName = overlayBlock.name
                        },
                    )
                    MapSearchResultRow(
                        block = inspectorBlock,
                        isSelected = selectedName == inspectorBlock.name,
                        minHeight = 52.dp,
                        trailingSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                        showDivider = false,
                        onClick = {
                            clicked += inspectorBlock.name
                            selectedName = inspectorBlock.name
                        },
                    )
                }
            }
        }

        val overlayRow = composeRule.onNodeWithTag("map_search_result_1000_1000")
        val inspectorRow = composeRule.onNodeWithTag("map_search_result_1001_1000")
        val _ = overlayRow.assertIsDisplayed()
        val _ = inspectorRow.assertIsDisplayed()
        val _ = overlayRow.assertIsSelected()
        val _ = inspectorRow.assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("map_search_result_health_1000_1000", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_search_result_health_1001_1000", useUnmergedTree = true).assertIsDisplayed()

        val selectedCd = RuntimeEnvironment.getApplication().getString(FeatureWorldToolsR.string.world_map_selected_region_cd)
        val _ = composeRule.onNodeWithContentDescription(selectedCd, useUnmergedTree = true).assertIsDisplayed()

        val containerBounds = composeRule.onNodeWithTag("map_search_rows_container").getUnclippedBoundsInRoot()
        val overlayBounds = overlayRow.getUnclippedBoundsInRoot()
        val inspectorBounds = inspectorRow.getUnclippedBoundsInRoot()
        assertTrue("Overlay row height (${overlayBounds.height}) must be >= 48.dp", overlayBounds.height >= 48.dp)
        assertTrue("Inspector row height (${inspectorBounds.height}) must be >= 52.dp", inspectorBounds.height >= 52.dp)
        assertTrue(
            "Divider between rows must separate overlay bottom (${overlayBounds.bottom}) from inspector top (${inspectorBounds.top})",
            inspectorBounds.top > overlayBounds.bottom,
        )
        assertEquals(
            "Final row with showDivider=false must end flush with container bottom",
            containerBounds.bottom.value,
            inspectorBounds.bottom.value,
            0.5f,
        )

        val _ = inspectorRow.performClick()
        assertEquals(listOf("Morris"), clicked)
        val _ = overlayRow.assertIsNotSelected()
        val _ = inspectorRow.assertIsSelected()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun mapPinsAdaptAcrossCyberpunkMetroAndPolishedPacks() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val prevState = app.host.session.state.value
        val prevRegion = app.host.session.region.value
        val prevPos = app.host.session.agentPosition.value
        val prevTracked = app.host.session.trackedFriendLocation.value
        try {
            val handle = MapScreenAccessibility.regionHandleForGrid(1000, 1000)
            setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
            setSessionFlow(
                app.host.session,
                "_region",
                RegionInfo(name = "Ahern", access = 13, handle = handle),
            )
            setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 30f))
            setSessionFlow(
                app.host.session,
                "_trackedFriendLocation",
                TrackedFriendLocation(
                    friendId = UUID(0L, 4242L),
                    friendName = "Zero Cool",
                    status = TrackedFriendLocation.Status.LOCATED,
                    globalX = 1000.0 * 256.0 + 128.0,
                    globalY = 1000.0 * 256.0 + 128.0,
                    gridX = 1000,
                    gridY = 1000,
                    localX = 128f,
                    localY = 128f,
                    regionHandle = handle,
                ),
            )

            var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
            var observedLook: ResolvedLook? = null
            composeRule.mainClock.autoAdvance = false

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                        observedLook = LocalLinkpointLook.current
                        Box(modifier = Modifier.size(width = 411.dp, height = 720.dp)) {
                            MapScreen(host = app.host)
                        }
                    }
                }
            }
            repeat(3) { composeRule.mainClock.advanceTimeByFrame() }

            val _ = composeRule.onNodeWithTag("map_friend_beacon").assertExists()
            assertTrue(observedLook?.badgeShape is CutCornerShape)

            composeRule.runOnUiThread { layoutPack = LayoutPacks.METRO }
            repeat(3) {
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
            val _ = composeRule.onNodeWithTag("map_friend_beacon").assertExists()
            assertEquals(RectangleShape, observedLook?.badgeShape)

            composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
            repeat(3) {
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
            val _ = composeRule.onNodeWithTag("map_friend_beacon").assertExists()
            assertTrue(observedLook?.badgeShape is RoundedCornerShape)
        } finally {
            setSessionFlow(app.host.session, "_state", prevState)
            setSessionFlow(app.host.session, "_region", prevRegion)
            setSessionFlow(app.host.session, "_agentPosition", prevPos)
            setSessionFlow(app.host.session, "_trackedFriendLocation", prevTracked)
        }
    }

    @Test
    fun floatingSearchKeepsFocusAndInputAcrossCompactHeightSwap() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val prevState = host.session.state.value
        val prevRegion = host.session.region.value
        val prevSubView = host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_MAP)
        try {
            host.session.cancelTeleportSession()
            host.setRlvaEnabled(false)
            val handle = MapScreenAccessibility.regionHandleForGrid(1000, 1000)
            setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionFlow(
                host.session,
                "_region",
                RegionInfo(name = "Ahern", access = 13, handle = handle),
            )
            host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "world")

            var viewportHeight by mutableStateOf(500.dp)
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.TERMINAL,
                    ) {
                        Box(modifier = Modifier.size(width = 360.dp, height = viewportHeight)) {
                            MapScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val searchInput = composeRule.onNodeWithTag("map_destination_input")
            val _ = searchInput.assertIsDisplayed().performClick()
            searchInput.performTextInput("Ahern")
            composeRule.waitForIdle()

            val _ = searchInput.assertIsFocused()
            val _ = searchInput.assertTextContains("Ahern")
            assertTrue("worldInput.textInputFocused must be true while focused", host.worldInput.textInputFocused)

            val tallSearchBounds = composeRule.onNodeWithTag("map_floating_search_bar").getUnclippedBoundsInRoot()
            val tallHudBounds = composeRule.onNodeWithTag("map_grid_hud").getUnclippedBoundsInRoot()
            assertTrue(
                "At 500.dp height, grid HUD (${tallHudBounds.top}) must sit below floating search (${tallSearchBounds.bottom})",
                tallHudBounds.top >= tallSearchBounds.bottom - 1.dp,
            )

            // Shrink across 220.dp / HORIZONTAL zoom-stack threshold on a 360.dp portrait phone
            // so floatingSearchEndInset drops to 8.dp (344.dp >= 340.dp) and placeFloatingSearchAndHudSideBySide flips true.
            composeRule.runOnUiThread { viewportHeight = 115.dp }
            composeRule.waitForIdle()

            val shortSearchBounds = composeRule.onNodeWithTag("map_floating_search_bar").getUnclippedBoundsInRoot()
            val shortHudBounds = composeRule.onNodeWithTag("map_grid_hud").getUnclippedBoundsInRoot()
            assertTrue(
                "At 115.dp height on 360.dp width, grid HUD (${shortHudBounds.left}) must sit side-by-side to the right of floating search (${shortSearchBounds.right})",
                shortHudBounds.left >= shortSearchBounds.right - 1.dp,
            )
            val _ = searchInput.assertIsFocused()
            assertTrue("worldInput.textInputFocused must stay true after shrinking below 220.dp", host.worldInput.textInputFocused)
            searchInput.performTextInput("/128")
            composeRule.waitForIdle()
            val _ = searchInput.assertTextContains("Ahern/128")

            // Expand back above 220.dp threshold (simulating soft keyboard dismissal)
            composeRule.runOnUiThread { viewportHeight = 500.dp }
            composeRule.waitForIdle()

            val restoredSearchBounds = composeRule.onNodeWithTag("map_floating_search_bar").getUnclippedBoundsInRoot()
            val restoredHudBounds = composeRule.onNodeWithTag("map_grid_hud").getUnclippedBoundsInRoot()
            assertTrue(
                "After expanding back to 500.dp, grid HUD (${restoredHudBounds.top}) must return below floating search (${restoredSearchBounds.bottom})",
                restoredHudBounds.top >= restoredSearchBounds.bottom - 1.dp,
            )
            val _ = searchInput.assertIsFocused()
            assertTrue("worldInput.textInputFocused must stay true after expanding above 220.dp", host.worldInput.textInputFocused)
            searchInput.performTextInput("/64")
            composeRule.waitForIdle()
            val _ = searchInput.assertTextContains("Ahern/128/64")
        } finally {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, prevSubView)
            setSessionFlow(host.session, "_state", prevState)
            setSessionFlow(host.session, "_region", prevRegion)
        }
    }

    @Test
    fun lcarsCompactPortraitInspectorRendersDualCapsuleHandleAndLeadingPanelSpine() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val prevState = host.session.state.value
        val prevRegion = host.session.region.value
        val prevSubView = host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_MAP)
        try {
            host.session.cancelTeleportSession()
            host.setRlvaEnabled(false)
            val handle = MapScreenAccessibility.regionHandleForGrid(1000, 1000)
            setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionFlow(
                host.session,
                "_region",
                RegionInfo(name = "Ahern", access = 13, handle = handle),
            )
            host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "world")

            var observedLook: ResolvedLook? = null
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.LCARS,
                    ) {
                        observedLook = LocalLinkpointLook.current
                        Box(modifier = Modifier.size(width = 390.dp, height = 720.dp)) {
                            MapScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val lcars = requireNotNull(observedLook).lcars
            val expectedHandleWidth = lcars.dragHandlePrimaryWidth + lcars.dragHandleGap + lcars.dragHandleSecondaryWidth

            val peekHandleBounds = composeRule.onNodeWithTag("map_inspector_handle")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "LCARS compact peek handle height (${peekHandleBounds.height}) must be >= 48.dp",
                peekHandleBounds.height >= 48.dp,
            )

            val collapsedDragHandleBounds = composeRule
                .onNodeWithTag(THEMED_SHEET_LCARS_DRAG_HANDLE_TAG, useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(
                "LCARS peek handle must render LcarsDualCapsuleHandle width",
                expectedHandleWidth.value,
                collapsedDragHandleBounds.width.value,
                1f,
            )

            // Expand compact portrait inspector and verify LcarsPanelSpine leading offset.
            val _ = composeRule.onNodeWithTag("map_inspector_handle").performClick()
            composeRule.waitForIdle()

            val spineBounds = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val scrollBounds = composeRule.onNodeWithTag("map_inspector_scroll")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertEquals(
                "LCARS panel spine width must match panelSpineTotalWidth",
                lcars.panelSpineTotalWidth.value,
                spineBounds.width.value,
                1f,
            )
            assertTrue(
                "LCARS panel spine height (${spineBounds.height}) must be > 0.dp",
                spineBounds.height > 0.dp,
            )
            assertTrue(
                "Expanded inspector content left (${scrollBounds.left}) must sit right of LCARS spine right (${spineBounds.right})",
                scrollBounds.left >= spineBounds.right - 0.5.dp,
            )
            val _ = composeRule
                .onNodeWithTag(THEMED_SHEET_LCARS_DRAG_HANDLE_TAG, useUnmergedTree = true)
                .assertIsDisplayed()
        } finally {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, prevSubView)
            setSessionFlow(host.session, "_state", prevState)
            setSessionFlow(host.session, "_region", prevRegion)
        }
    }

    @Test
    fun lcarsTwoPaneInspectorRendersDualCapsuleHandleAndLeadingPanelSpine() {
        RuntimeEnvironment.setQualifiers("+w1000dp-h720dp-xhdpi")
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val prevState = host.session.state.value
        val prevRegion = host.session.region.value
        val prevSubView = host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_MAP)
        try {
            host.session.cancelTeleportSession()
            host.setRlvaEnabled(false)
            val handle = MapScreenAccessibility.regionHandleForGrid(1000, 1000)
            setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionFlow(
                host.session,
                "_region",
                RegionInfo(name = "Ahern", access = 13, handle = handle),
            )
            host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "world")

            val expandedLayoutClass = WindowLayoutClass(
                widthDp = 1000f,
                heightDp = 720f,
            )
            var observedLook: ResolvedLook? = null
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides true,
                    LocalWindowLayoutClass provides expandedLayoutClass,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.LCARS,
                    ) {
                        observedLook = LocalLinkpointLook.current
                        Box(modifier = Modifier.size(width = 1000.dp, height = 720.dp)) {
                            MapScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val lcars = requireNotNull(observedLook).lcars
            val expectedHandleWidth = lcars.dragHandlePrimaryWidth + lcars.dragHandleGap + lcars.dragHandleSecondaryWidth

            composeRule.onNodeWithTag("map_inspector_handle").assertDoesNotExist()
            val dragHandleBounds = composeRule
                .onNodeWithTag(THEMED_SHEET_LCARS_DRAG_HANDLE_TAG, useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(
                "Two-pane LCARS inspector must render LcarsDualCapsuleHandle via ThemedDockedSheetSurface",
                expectedHandleWidth.value,
                dragHandleBounds.width.value,
                1f,
            )

            val spineBounds = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val scrollBounds = composeRule.onNodeWithTag("map_inspector_scroll")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertEquals(
                "Two-pane LCARS panel spine width must match panelSpineTotalWidth",
                lcars.panelSpineTotalWidth.value,
                spineBounds.width.value,
                1f,
            )
            assertTrue(
                "Two-pane LCARS panel spine height (${spineBounds.height}) must be > 0.dp",
                spineBounds.height > 0.dp,
            )
            assertTrue(
                "Two-pane inspector content left (${scrollBounds.left}) must sit right of LCARS spine right (${spineBounds.right})",
                scrollBounds.left >= spineBounds.right - 0.5.dp,
            )
        } finally {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, prevSubView)
            setSessionFlow(host.session, "_state", prevState)
            setSessionFlow(host.session, "_region", prevRegion)
        }
    }
}
