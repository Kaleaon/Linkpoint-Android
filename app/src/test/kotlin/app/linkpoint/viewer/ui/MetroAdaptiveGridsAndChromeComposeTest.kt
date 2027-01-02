package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.inventoryLayoutMode
import app.linkpoint.viewer.data.inventoryLayoutModeOverride
import app.linkpoint.viewer.data.placesLayoutModeOverride
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MetroAdaptiveGridsAndChromeComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("10000000-0000-0000-0000-000000000001")
    private val myOutfitsId = UUID.fromString("10000000-0000-0000-0000-000000000002")
    private val cofId = UUID.fromString("10000000-0000-0000-0000-000000000003")
    private val favoritesId = UUID.fromString("10000000-0000-0000-0000-000000000004")
    private val landmarksId = UUID.fromString("10000000-0000-0000-0000-000000000005")
    private val outfitIds = listOf(
        UUID.fromString("20000000-0000-0000-0000-000000000001"),
        UUID.fromString("20000000-0000-0000-0000-000000000002"),
        UUID.fromString("20000000-0000-0000-0000-000000000003"),
        UUID.fromString("20000000-0000-0000-0000-000000000004"),
    )
    private val favLandmarkIds = listOf(
        UUID.fromString("30000000-0000-0000-0000-000000000001"),
        UUID.fromString("30000000-0000-0000-0000-000000000002"),
        UUID.fromString("30000000-0000-0000-0000-000000000003"),
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    private fun sampleInventory(): InventoryState {
        val root = InventoryFolder(id = rootId, parentId = UUID(0L, 0L), name = "My Inventory", typeDefault = 8, version = 1)
        val myOutfits = InventoryFolder(id = myOutfitsId, parentId = rootId, name = "My Outfits", typeDefault = 48, version = 1)
        val cof = InventoryFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46, version = 1)
        val favorites = InventoryFolder(id = favoritesId, parentId = rootId, name = "Favorites", typeDefault = 23, version = 1)
        val landmarks = InventoryFolder(id = landmarksId, parentId = rootId, name = "Landmarks", typeDefault = 3, version = 1)
        val outfitFolders = outfitIds.mapIndexed { idx, id ->
            InventoryFolder(id = id, parentId = myOutfitsId, name = "Outfit ${idx + 1}", typeDefault = 47, version = 1)
        }
        val favoriteItems = favLandmarkIds.mapIndexed { idx, id ->
            InventoryItem(
                id = id,
                parentId = favoritesId,
                name = "Favorite Plaza ${idx + 1}",
                description = "Central square ${idx + 1}",
                assetType = 3,
                invType = 3,
                assetId = UUID(0x4000L, idx.toLong() + 1L),
            )
        }
        val landmarkItems = favLandmarkIds.mapIndexed { idx, id ->
            InventoryItem(
                id = UUID(0x5000L, idx.toLong() + 1L),
                parentId = landmarksId,
                name = "Landmark Harbor ${idx + 1}",
                description = "Dock ${idx + 1}",
                assetType = 3,
                invType = 3,
                assetId = UUID(0x4000L, idx.toLong() + 1L),
            )
        }
        val allFolders = buildMap {
            put(rootId, root)
            put(myOutfitsId, myOutfits)
            put(cofId, cof)
            put(favoritesId, favorites)
            put(landmarksId, landmarks)
            outfitFolders.forEach { put(it.id, it) }
        }
        return InventoryState(
            rootId = rootId,
            folders = allFolders,
            items = mapOf(
                favoritesId to favoriteItems,
                landmarksId to landmarkItems,
            ),
            loaded = setOf(rootId, myOutfitsId, cofId, favoritesId, landmarksId),
        )
    }

    @Test
    fun inventoryScreenOpensInGridUnderMetroWhenUnsetAndRespectsSavedListOverride() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.sp.edit { remove(Prefs.KEY_INVENTORY_LAYOUT_MODE) }
        assertNull(host.prefs.inventoryLayoutModeOverride)
        setSessionInventory(host.session, sampleInventory())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_content_grid").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_content_list").assertDoesNotExist()
        assertNull("Applying Metro default must not overwrite unset preference", host.prefs.inventoryLayoutModeOverride)

        // Switching to list mode saves an explicit override that survives reload under Metro.
        val _ = composeRule.onNodeWithTag("inventory_layout_mode_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(InventoryLayoutMode.LIST.prefValue, host.prefs.inventoryLayoutModeOverride)
        val _ = composeRule.onNodeWithTag("inventory_content_list").assertIsDisplayed()
    }

    @Test
    fun inventoryScreenKeepsExplicitListPreferenceUnderMetro() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
        setSessionInventory(host.session, sampleInventory())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_content_list").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_content_grid").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun outfitsAppearanceScreenAndLookbookSheetRenderMoreThanTwoAdaptiveColumnsOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleInventory())
        setConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                        OutfitsAppearanceScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("outfit_card_${outfitIds[2]}"))
            composeRule.waitForIdle()

            val firstBounds = composeRule.onNodeWithTag("outfit_card_${outfitIds[0]}").getUnclippedBoundsInRoot()
            val secondBounds = composeRule.onNodeWithTag("outfit_card_${outfitIds[1]}").getUnclippedBoundsInRoot()
            val thirdBounds = composeRule.onNodeWithTag("outfit_card_${outfitIds[2]}").getUnclippedBoundsInRoot()

            assertTrue(
                "OutfitsAppearanceScreen must render at least 3 columns on tablet width (card0=$firstBounds, card1=$secondBounds, card2=$thirdBounds)",
                secondBounds.left > firstBounds.left && thirdBounds.left > secondBounds.left,
            )
            val _ = composeRule.onNodeWithTag("outfits_view_mode_toggle")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        } finally {
            setConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun outfitLookbookSheetRendersAdaptiveMultiColumnGridOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, sampleInventory())
        setConnectionState(host.session, ConnectionState.CONNECTED)

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                        OutfitLookbookSheet(
                            host = host,
                            onClose = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("outfit_lookbook_grid").assertIsDisplayed()
            val card0 = composeRule.onNodeWithTag("lookbook_outfit_card_${outfitIds[0]}").getUnclippedBoundsInRoot()
            val card1 = composeRule.onNodeWithTag("lookbook_outfit_card_${outfitIds[1]}").getUnclippedBoundsInRoot()
            val card2 = composeRule.onNodeWithTag("lookbook_outfit_card_${outfitIds[2]}").getUnclippedBoundsInRoot()

            assertTrue(
                "OutfitLookbookSheet must scale beyond 2 columns on tablet width (card0=$card0, card1=$card1, card2=$card2)",
                card1.left > card0.left && card2.left > card1.left,
            )
        } finally {
            setConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun placesDrawerUsesAdaptiveTilesUnderMetroExpandsOnTabletTogglesAndDisablesTilesInReorderMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.sp.edit { remove(Prefs.KEY_PLACES_LAYOUT_MODE) }
        setSessionInventory(host.session, sampleInventory())
        setConnectionState(host.session, ConnectionState.CONNECTED)
        host.openPlacesDrawer(PlacesTab.FAVORITES)

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                        Box(Modifier.fillMaxSize()) {
                            PlacesDrawer(
                                host = host,
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("places_drawer")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(421.dp)
            val _ = composeRule.onNodeWithTag("places_favorites_grid").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_view_mode_toggle")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)

            // Reorder mode disables tile layout and forces single-column list.
            val _ = composeRule.onNodeWithTag("places_favorites_reorder_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("places_favorites_list").assertIsDisplayed()
            composeRule.onNodeWithTag("places_favorites_grid").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("places_view_mode_toggle").assertIsNotEnabled()

            // Exit reorder mode -> adaptive tiles return.
            val _ = composeRule.onNodeWithTag("places_favorites_reorder_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("places_favorites_grid").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_view_mode_toggle").assertIsEnabled()

            // Toggle manually to list mode and verify list renders.
            val _ = composeRule.onNodeWithTag("places_view_mode_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("places_favorites_list").assertIsDisplayed()
            composeRule.onNodeWithTag("places_favorites_grid").assertDoesNotExist()
            assertEquals(InventoryLayoutMode.LIST.prefValue, host.prefs.placesLayoutModeOverride)

            // Switch to Landmarks tab and toggle back to adaptive tiles.
            val _ = composeRule.onNodeWithTag("places_tab_landmarks").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("places_landmarks_list").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_view_mode_toggle")
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("places_landmarks_grid").assertIsDisplayed()
            assertEquals(InventoryLayoutMode.GRID.prefValue, host.prefs.placesLayoutModeOverride)
        } finally {
            host.closePlacesDrawer()
            setConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun placesDrawerTileGridRendersCompactTilesWithTwoFullRowsAboveTheFoldAndOverflowActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.sp.edit { remove(Prefs.KEY_PLACES_LAYOUT_MODE) }
        val sixFavIds = (1..6).map { idx -> UUID(0x6100L, idx.toLong()) }
        val sixFavorites = sixFavIds.mapIndexed { idx, id ->
            InventoryItem(
                id = id,
                parentId = favoritesId,
                name = "Favorite Plaza ${idx + 1}",
                description = "Central square ${idx + 1}",
                assetType = 3,
                invType = 3,
                assetId = UUID(0x6200L, idx.toLong() + 1L),
            )
        }
        val baseInv = sampleInventory()
        setSessionInventory(
            host.session,
            baseInv.copy(
                items = baseInv.items + (favoritesId to sixFavorites),
            ),
        )
        setConnectionState(host.session, ConnectionState.CONNECTED)
        host.openPlacesDrawer(PlacesTab.FAVORITES)

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                        Box(Modifier.fillMaxSize()) {
                            PlacesDrawer(
                                host = host,
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val drawerBounds = composeRule.onNodeWithTag("places_drawer").getUnclippedBoundsInRoot()
            val tileBounds = sixFavIds.map { id ->
                val node = composeRule.onNodeWithTag("places_landmark_row_$id").assertIsDisplayed()
                val bounds = node.getUnclippedBoundsInRoot()
                assertTrue("Tile $id must render under 140dp tall (actual=${bounds.height})", bounds.height < 140.dp)
                assertTrue(
                    "Tile $id must fit inside drawer viewport without clipping (tileBottom=${bounds.bottom}, drawerBottom=${drawerBounds.bottom})",
                    bounds.bottom <= drawerBounds.bottom,
                )
                bounds
            }
            // Verify 2 full rows of 3 tiles (row 1: 0,1,2; row 2: 3,4,5)
            assertTrue("Row 1 must span 3 columns", tileBounds[1].left > tileBounds[0].left && tileBounds[2].left > tileBounds[1].left)
            assertTrue("Row 2 must render below Row 1", tileBounds[3].top >= tileBounds[0].bottom)
            assertTrue("Row 2 must span 3 columns", tileBounds[4].left > tileBounds[3].left && tileBounds[5].left > tileBounds[4].left)

            // Verify tile view places Show on Map & Copy SLurl in the overflow menu while keeping 48dp targets
            val firstId = sixFavIds.first()
            composeRule.onNodeWithTag("places_landmark_action_map_$firstId").assertDoesNotExist()
            composeRule.onNodeWithTag("places_landmark_action_copy_slurl_$firstId").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("places_landmark_action_teleport_$firstId")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("places_pin_toggle_$firstId")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("places_landmark_more_$firstId")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("places_landmark_action_map_$firstId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_landmark_action_copy_slurl_$firstId").assertIsDisplayed()

            // Toggle to List view and verify PlacesLandmarkRow inline actions return
            val _ = composeRule.onNodeWithTag("places_view_mode_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("places_favorites_list").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_landmark_action_map_$firstId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_landmark_action_copy_slurl_$firstId").assertIsDisplayed()
        } finally {
            host.closePlacesDrawer()
            setConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun worldChatBarAndRadarScreenRenderCleanlyUnderMetroTopPivot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setConnectionState(host.session, ConnectionState.CONNECTED)

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                        Box(Modifier.fillMaxSize()) {
                            RadarScreen(host = host)
                            WorldChatBar(
                                host = host,
                                focusRequester = FocusRequester(),
                                onOpenFullChat = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_chat_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("radar_canvas").assertIsDisplayed()
        } finally {
            setConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun placesDrawerModalTileGridRendersThreeColumnsWithVisibleTeleportLabelsOn1024dpTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.sp.edit { remove(Prefs.KEY_PLACES_LAYOUT_MODE) }
        val sixFavIds = (1..6).map { idx -> UUID(0x7100L, idx.toLong()) }
        val sixLandmarkIds = (1..6).map { idx -> UUID(0x7200L, idx.toLong()) }
        val baseInv = sampleInventory()
        setSessionInventory(
            host.session,
            baseInv.copy(
                items = baseInv.items + mapOf(
                    favoritesId to sixFavIds.mapIndexed { idx, id ->
                        InventoryItem(
                            id = id,
                            parentId = favoritesId,
                            name = "Modal Plaza ${idx + 1}",
                            description = "Square ${idx + 1}",
                            assetType = 3,
                            invType = 3,
                            assetId = UUID(0x7300L, idx.toLong() + 1L),
                        )
                    },
                    landmarksId to sixLandmarkIds.mapIndexed { idx, id ->
                        InventoryItem(
                            id = id,
                            parentId = landmarksId,
                            name = "Modal Harbor ${idx + 1}",
                            description = "Dock ${idx + 1}",
                            assetType = 3,
                            invType = 3,
                            assetId = UUID(0x7400L, idx.toLong() + 1L),
                        )
                    },
                ),
            ),
        )
        setConnectionState(host.session, ConnectionState.CONNECTED)
        host.openPlacesDrawer(PlacesTab.FAVORITES)
        val teleportLabel = app.getString(FeatureWorldToolsR.string.world_map_landmarks_teleport)

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                        Box(Modifier.fillMaxSize()) {
                            PlacesDrawer(
                                host = host,
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("places_favorites_grid").assertIsDisplayed()
            val favBounds = sixFavIds.map { id ->
                val _ = composeRule.onNodeWithTag("places_landmark_action_teleport_$id")
                    .assertIsDisplayed()
                    .assertTextContains(teleportLabel)
                composeRule.onNodeWithTag("places_landmark_row_$id")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
            }
            assertTrue(
                "Modal Favorites must render 3 columns on row 1 (bounds=$favBounds)",
                favBounds[1].left > favBounds[0].left && favBounds[2].left > favBounds[1].left,
            )
            assertTrue(
                "Modal Favorites 4th tile must wrap to row 2 under column 1 (tile0=${favBounds[0]}, tile3=${favBounds[3]})",
                favBounds[3].top >= favBounds[0].bottom && abs(favBounds[3].left.value - favBounds[0].left.value) <= 2f,
            )

            val _ = composeRule.onNodeWithTag("places_tab_landmarks").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("places_landmarks_grid").assertIsDisplayed()
            val landmarkBounds = sixLandmarkIds.take(4).map { id ->
                val _ = composeRule.onNodeWithTag("places_landmark_action_teleport_$id")
                    .assertIsDisplayed()
                    .assertTextContains(teleportLabel)
                composeRule.onNodeWithTag("places_landmark_row_$id")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
            }
            assertTrue(
                "Modal Landmarks must render 3 columns on row 1 (bounds=$landmarkBounds)",
                landmarkBounds[1].left > landmarkBounds[0].left && landmarkBounds[2].left > landmarkBounds[1].left,
            )
            assertTrue(
                "Modal Landmarks 4th tile must wrap to row 2 under column 1 (tile0=${landmarkBounds[0]}, tile3=${landmarkBounds[3]})",
                landmarkBounds[3].top >= landmarkBounds[0].bottom &&
                    abs(landmarkBounds[3].left.value - landmarkBounds[0].left.value) <= 2f,
            )
        } finally {
            host.closePlacesDrawer()
            setConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun placesDrawerDockedRendersTwoColumnsWithTeleportLabelsOn840dpTablet() {
        assertDockedPlacesTwoColumnsWithTeleportLabels(viewportWidthDp = 840.dp, viewportHeightDp = 768.dp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun placesDrawerDockedRendersTwoColumnsWithTeleportLabelsOn1024dpTablet() {
        assertDockedPlacesTwoColumnsWithTeleportLabels(viewportWidthDp = 1024.dp, viewportHeightDp = 768.dp)
    }

    private fun assertDockedPlacesTwoColumnsWithTeleportLabels(
        viewportWidthDp: Dp,
        viewportHeightDp: Dp,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.sp.edit { remove(Prefs.KEY_PLACES_LAYOUT_MODE) }
        val fourFavIds = (1..4).map { idx -> UUID(0x7500L, idx.toLong()) }
        val baseInv = sampleInventory()
        setSessionInventory(
            host.session,
            baseInv.copy(
                items = baseInv.items + (
                    favoritesId to fourFavIds.mapIndexed { idx, id ->
                        InventoryItem(
                            id = id,
                            parentId = favoritesId,
                            name = "Docked Plaza ${idx + 1}",
                            description = "Square ${idx + 1}",
                            assetType = 3,
                            invType = 3,
                            assetId = UUID(0x7600L, idx.toLong() + 1L),
                        )
                    }
                    ),
            ),
        )
        setConnectionState(host.session, ConnectionState.CONNECTED)
        host.openPlacesDrawer(PlacesTab.FAVORITES)
        val teleportLabel = app.getString(FeatureWorldToolsR.string.world_map_landmarks_teleport)
        val layout = computeDockedToolHostLayout(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            hudTopClearance = 66.dp,
            widthTier = ActiveWorldTool.PLACES.dockedWidthTier,
        )
        assertEquals(DockedToolHostWidthTier.CREATIVE_STUDIO, layout.widthTier)
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, layout.placement)
        val liveViewportSpan = viewportWidthDp - layout.trailingReservedWidthDp
        assertTrue(
            "Docked Places at $viewportWidthDp must preserve live 3D viewport floor ($liveViewportSpan >= $HUD_DOCKED_CREATIVE_STUDIO_WIDE_LIVE_VIEWPORT_FLOOR)",
            liveViewportSpan >= HUD_DOCKED_CREATIVE_STUDIO_WIDE_LIVE_VIEWPORT_FLOOR,
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                        Box(Modifier.width(layout.widthDp).height(layout.maxHeightDp)) {
                            PlacesDrawer(
                                host = host,
                                onDismiss = {},
                                embeddedInSheet = true,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("places_favorites_grid").assertIsDisplayed()
            val tileBounds = fourFavIds.map { id ->
                val _ = composeRule.onNodeWithTag("places_landmark_action_teleport_$id")
                    .assertIsDisplayed()
                    .assertTextContains(teleportLabel)
                composeRule.onNodeWithTag("places_landmark_row_$id")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
            }
            assertTrue(
                "Docked Places at $viewportWidthDp must render 2 columns on row 1 (tile0=${tileBounds[0]}, tile1=${tileBounds[1]})",
                tileBounds[1].left > tileBounds[0].left,
            )
            assertTrue(
                "Docked Places at $viewportWidthDp must wrap 3rd tile to row 2 under column 1 (tile0=${tileBounds[0]}, tile2=${tileBounds[2]})",
                tileBounds[2].top >= tileBounds[0].bottom && abs(tileBounds[2].left.value - tileBounds[0].left.value) <= 2f,
            )
        } finally {
            host.closePlacesDrawer()
            setConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land", fontScale = 1.5f)
    fun placesDrawerTileGridsCollapseToSingleColumnAt150PercentFontScale() {
        assertPlacesGridsCollapseToSingleColumnAtLargeFontScale()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land", fontScale = 2.0f)
    fun placesDrawerTileGridsCollapseToSingleColumnAt200PercentFontScale() {
        assertPlacesGridsCollapseToSingleColumnAtLargeFontScale()
    }

    private fun assertPlacesGridsCollapseToSingleColumnAtLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.sp.edit { remove(Prefs.KEY_PLACES_LAYOUT_MODE) }
        val baseInv = sampleInventory()
        val landmarkIds = (1..3).map { idx -> UUID(0x5000L, idx.toLong()) }
        setSessionInventory(host.session, baseInv)
        setConnectionState(host.session, ConnectionState.CONNECTED)
        host.openPlacesDrawer(PlacesTab.FAVORITES)
        val wideDockedLayout = computeDockedToolHostLayout(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            widthTier = ActiveWorldTool.PLACES.dockedWidthTier,
        )
        var renderEmbeddedDocked by mutableStateOf(false)

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                        if (renderEmbeddedDocked) {
                            Box(Modifier.width(wideDockedLayout.widthDp).height(wideDockedLayout.maxHeightDp)) {
                                PlacesDrawer(
                                    host = host,
                                    onDismiss = {},
                                    embeddedInSheet = true,
                                )
                            }
                        } else {
                            Box(Modifier.fillMaxSize()) {
                                PlacesDrawer(
                                    host = host,
                                    onDismiss = {},
                                )
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Modal 720dp drawer: Favorites & Landmarks both collapse to 1 column.
            assertSingleColumnGrid("places_favorites_grid", favLandmarkIds[0], favLandmarkIds[1])
            val _ = composeRule.onNodeWithTag("places_tab_landmarks").performClick()
            composeRule.waitForIdle()
            assertSingleColumnGrid("places_landmarks_grid", landmarkIds[0], landmarkIds[1])

            // Wide docked drawer: Favorites & Landmarks both collapse to 1 column.
            composeRule.runOnUiThread { renderEmbeddedDocked = true }
            composeRule.waitForIdle()
            assertSingleColumnGrid("places_landmarks_grid", landmarkIds[0], landmarkIds[1])
            val _ = composeRule.onNodeWithTag("places_tab_favorites").performClick()
            composeRule.waitForIdle()
            assertSingleColumnGrid("places_favorites_grid", favLandmarkIds[0], favLandmarkIds[1])
        } finally {
            host.closePlacesDrawer()
            setConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    private fun assertSingleColumnGrid(
        gridTag: String,
        firstId: UUID,
        secondId: UUID,
    ) {
        val gridBounds = composeRule.onNodeWithTag(gridTag)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag(gridTag)
            .performScrollToNode(hasTestTag("places_landmark_row_$firstId"))
        val firstBounds = composeRule.onNodeWithTag("places_landmark_row_$firstId")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag(gridTag)
            .performScrollToNode(hasTestTag("places_landmark_row_$secondId"))
        val secondBounds = composeRule.onNodeWithTag("places_landmark_row_$secondId")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "$gridTag must collapse to 1 full-width column at large font scale (grid=$gridBounds, first=$firstBounds, second=$secondBounds)",
            firstBounds.width >= gridBounds.width - 4.dp &&
                secondBounds.width >= gridBounds.width - 4.dp &&
                abs(secondBounds.left.value - firstBounds.left.value) <= 2f &&
                abs(secondBounds.right.value - firstBounds.right.value) <= 2f,
        )
    }
}
