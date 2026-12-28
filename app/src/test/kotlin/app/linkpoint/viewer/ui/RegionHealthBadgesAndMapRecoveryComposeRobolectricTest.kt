package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.RegionHealthBadge
import app.linkpoint.viewer.ui.components.SearchableTeleportHistoryDropdown
import app.linkpoint.viewer.ui.crystal.TeleportModalSheet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class RegionHealthBadgesAndMapRecoveryComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun block(x: Int, y: Int, name: String, access: Int, agents: Int = 3): MapBlockInfo = MapBlockInfo(
        x = x,
        y = y,
        name = name,
        access = access,
        regionFlags = 0L,
        waterHeight = 20,
        agents = agents,
        mapImageId = Messages.NULL_UUID,
    )

    @Test
    fun regionHealthBadgeRendersOnlineOfflineAndOmitsUnknown() {
        val now = System.currentTimeMillis()
        val stale = now - MapTiles.REGION_HEALTH_FRESHNESS_MS - 1_000L

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    RegionHealthBadge(
                        block = block(1000, 1000, "Ahern", access = 13),
                        fetchedAtMs = now,
                        nowMs = now,
                        testTag = "badge_online",
                    )
                    RegionHealthBadge(
                        block = block(1001, 1000, "DownSim", access = 254),
                        fetchedAtMs = now,
                        nowMs = now,
                        testTag = "badge_offline",
                    )
                    RegionHealthBadge(
                        block = block(1002, 1000, "StaleSim", access = 13),
                        fetchedAtMs = stale,
                        nowMs = now,
                        testTag = "badge_stale",
                    )
                    RegionHealthBadge(
                        block = null,
                        fetchedAtMs = now,
                        nowMs = now,
                        testTag = "badge_missing",
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("badge_online")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Online")))
        val _ = composeRule.onNodeWithTag("badge_offline")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Offline")))
        composeRule.onNodeWithTag("badge_stale").assertDoesNotExist()
        composeRule.onNodeWithTag("badge_missing").assertDoesNotExist()
    }

    @Test
    fun placesLandmarkRowAndHistoryRowRenderSharedRegionHealthBadgeOnlyWhenKnown() {
        val folderId = UUID.randomUUID()
        val onlineItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Ahern Plaza",
            assetType = 3,
            invType = 3,
            description = "Central hub",
            assetId = UUID.randomUUID(),
        )
        val offlineItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Down Sandbox",
            assetType = 3,
            invType = 3,
            description = "Offline region",
            assetId = UUID.randomUUID(),
        )
        val unknownItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Unknown Spot",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val onlineHistory = TeleportHistoryEntry(
            regionName = "Ahern",
            regionHandle = MapTiles.regionHandle(1000, 1000),
            x = 128f,
            y = 128f,
            z = 25f,
            timestampMs = 1001L,
        )
        val offlineHistory = TeleportHistoryEntry(
            regionName = "DownSim",
            regionHandle = MapTiles.regionHandle(1001, 1000),
            x = 64f,
            y = 64f,
            z = 25f,
            timestampMs = 1002L,
        )
        val unknownHistory = TeleportHistoryEntry(
            regionName = "FarSim",
            regionHandle = MapTiles.regionHandle(1002, 1000),
            x = 32f,
            y = 32f,
            z = 25f,
            timestampMs = 1003L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    PlacesLandmarkRow(
                        item = onlineItem,
                        isPinned = true,
                        canTeleport = true,
                        canTogglePin = true,
                        canEdit = false,
                        canDelete = false,
                        onTeleport = {},
                        onTogglePin = {},
                        onCopySlurl = {},
                        onShareSlurl = {},
                        onPreviewOnMap = {},
                        onEdit = {},
                        onDelete = {},
                        regionHealth = MapTiles.RegionHealth.ONLINE,
                    )
                    PlacesLandmarkRow(
                        item = offlineItem,
                        isPinned = false,
                        canTeleport = true,
                        canTogglePin = true,
                        canEdit = false,
                        canDelete = false,
                        onTeleport = {},
                        onTogglePin = {},
                        onCopySlurl = {},
                        onShareSlurl = {},
                        onPreviewOnMap = {},
                        onEdit = {},
                        onDelete = {},
                        regionHealth = MapTiles.RegionHealth.OFFLINE,
                    )
                    PlacesLandmarkRow(
                        item = unknownItem,
                        isPinned = false,
                        canTeleport = true,
                        canTogglePin = true,
                        canEdit = false,
                        canDelete = false,
                        onTeleport = {},
                        onTogglePin = {},
                        onCopySlurl = {},
                        onShareSlurl = {},
                        onPreviewOnMap = {},
                        onEdit = {},
                        onDelete = {},
                        regionHealth = MapTiles.RegionHealth.UNKNOWN,
                    )
                    PlacesHistoryRow(
                        entry = onlineHistory,
                        canTeleport = true,
                        onTeleport = {},
                        onPreviewOnMap = {},
                        onShowQr = {},
                        regionHealth = MapTiles.RegionHealth.ONLINE,
                    )
                    PlacesHistoryRow(
                        entry = offlineHistory,
                        canTeleport = true,
                        onTeleport = {},
                        onPreviewOnMap = {},
                        onShowQr = {},
                        regionHealth = MapTiles.RegionHealth.OFFLINE,
                    )
                    PlacesHistoryRow(
                        entry = unknownHistory,
                        canTeleport = true,
                        onTeleport = {},
                        onPreviewOnMap = {},
                        onShowQr = {},
                        regionHealth = MapTiles.RegionHealth.UNKNOWN,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("places_landmark_health_${onlineItem.id}", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Online")))
        val _ = composeRule.onNodeWithTag("places_landmark_health_${offlineItem.id}", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Offline")))
        composeRule.onNodeWithTag("places_landmark_health_${unknownItem.id}", useUnmergedTree = true).assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("places_history_health_Ahern_1001", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Online")))
        val _ = composeRule.onNodeWithTag("places_history_health_DownSim_1002", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Offline")))
        composeRule.onNodeWithTag("places_history_health_FarSim_1003", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun worldMapLandmarksPanelRendersBadgesFromFreshMapBlocksAndOmitsUnknown() {
        val now = System.currentTimeMillis()
        val onlineId = UUID.randomUUID()
        val offlineId = UUID.randomUUID()
        val unresolvedId = UUID.randomUUID()

        val landmarks = listOf(
            ResolvedLandmark(
                itemId = onlineId,
                assetId = UUID.randomUUID(),
                name = "Online Landmark",
                description = "",
                isFavorite = true,
                regionHandle = MapTiles.regionHandle(1000, 1000),
                regionName = "Ahern",
                gridX = 1000,
                gridY = 1000,
                status = ResolvedLandmark.Status.RESOLVED,
            ),
            ResolvedLandmark(
                itemId = offlineId,
                assetId = UUID.randomUUID(),
                name = "Offline Landmark",
                description = "",
                isFavorite = false,
                regionHandle = MapTiles.regionHandle(1001, 1000),
                regionName = "DownSim",
                gridX = 1001,
                gridY = 1000,
                status = ResolvedLandmark.Status.RESOLVED,
            ),
            ResolvedLandmark(
                itemId = unresolvedId,
                assetId = UUID.randomUUID(),
                name = "Pending Landmark",
                description = "",
                isFavorite = false,
                status = ResolvedLandmark.Status.PENDING,
            ),
        )
        val mapBlocks = mapOf(
            (1000 to 1000) to block(1000, 1000, "Ahern", access = 13),
            (1001 to 1000) to block(1001, 1000, "DownSim", access = 254),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapLandmarksPanel(
                    landmarks = landmarks,
                    onLocateLandmark = {},
                    onTeleportLandmark = {},
                    onRefreshLandmarks = {},
                    mapBlocks = mapBlocks,
                    mapBlocksFetchedAtMs = now,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_map_landmark_health_$onlineId")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Online")))
        val _ = composeRule.onNodeWithTag("world_map_landmark_health_$offlineId")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Offline")))
        composeRule.onNodeWithTag("world_map_landmark_health_$unresolvedId").assertDoesNotExist()
    }

    @Test
    fun teleportHistoryDropdownRendersSharedRegionHealthBadge() {
        val now = System.currentTimeMillis()
        val entries = listOf(
            TeleportHistoryEntry(
                regionName = "Ahern",
                regionHandle = MapTiles.regionHandle(1000, 1000),
                x = 128f,
                y = 128f,
                z = 30f,
                timestampMs = now - 5_000L,
            ),
        )
        val mapBlocks = mapOf(
            (1000 to 1000) to block(1000, 1000, "Ahern", access = 254),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SearchableTeleportHistoryDropdown(
                    entries = entries,
                    onSelectEntry = {},
                    expanded = true,
                    mapBlocks = mapBlocks,
                    mapBlocksFetchedAtMs = now,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("teleport_region_health_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Offline")))
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun mapScreenPreSessionTeleportExceptionOpensTeleportModalSheetRecovery() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        session.cancelTeleportSession()

        val stateField = session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        var disconnectedCallbackInvoked = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.CYBERPUNK) {
                    Box(Modifier.fillMaxSize()) {
                        TeleportModalSheet(session = session)
                    }
                }
            }
        }

        runBlocking {
            handleMapTeleportRequest(
                session = session,
                dest = SlurlDestination(region = "Morris", x = 128, y = 128, z = 30),
                disconnectedMessage = "Disconnected",
                fallbackErrorMessage = "Teleport failed",
                onDisconnected = { disconnectedCallbackInvoked = true },
                performTeleport = { throw java.io.IOException("Region lookup service unavailable") },
            )
        }
        composeRule.waitForIdle()

        assertFalse("Pre-session IO error must not route through disconnected snackbar", disconnectedCallbackInvoked)
        val tpState = session.teleportSession.value
        assertNotNull("Pre-session teleport error must populate teleportSession for recovery", tpState)
        assertEquals(TeleportPhase.FAILED, tpState?.phase)
        assertEquals("Morris", tpState?.destination)
        assertEquals("Teleport failed", tpState?.error)

        val _ = composeRule.onNodeWithTag("teleport_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Retry").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Home").assertIsDisplayed()
    }

    @Test
    fun teleportHistoryDropdownClearAllShowsUndoSnackbarAndRespectsGridSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val agniEntry = TeleportHistoryEntry(
            regionName = "Ahern",
            regionHandle = MapTiles.regionHandle(1000, 1000),
            x = 128f,
            y = 128f,
            z = 30f,
            timestampMs = 5_000L,
        )
        val aditiEntry = TeleportHistoryEntry(
            regionName = "Morris",
            regionHandle = MapTiles.regionHandle(1001, 1000),
            x = 64f,
            y = 64f,
            z = 25f,
            timestampMs = 6_000L,
        )
        host.prefs.saveRecentTeleportLocations(Grid.AGNI.key, listOf(agniEntry))
        host.prefs.saveRecentTeleportLocations(Grid.ADITI.key, listOf(aditiEntry))
        host.selectActiveGrid(Grid.AGNI.key)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val ctx = LocalContext.current
            val recentLocations by host.recentTeleportLocations.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    SearchableTeleportHistoryDropdown(
                        entries = recentLocations,
                        onSelectEntry = {},
                        onClearHistory = { clearRecentTeleportHistoryWithUndo(host, ctx, snack) },
                        expanded = true,
                    )
                    LinkpointSnackbarHost(
                        hostState = snack,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("teleport_history_clear_all").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<TeleportHistoryEntry>(), host.recentTeleportLocations.value)
        val _ = composeRule.onNodeWithTag("undo_snackbar_action").assertIsDisplayed()

        // Switch active grid before tapping Undo: restoring Agni must not clobber Aditi's active list.
        host.selectActiveGrid(Grid.ADITI.key)
        composeRule.waitForIdle()
        assertEquals(listOf("Morris"), host.recentTeleportLocations.value.map { it.regionName })

        val _ = composeRule.onNodeWithTag("undo_snackbar_action").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("Morris"), host.recentTeleportLocations.value.map { it.regionName })
        assertEquals(
            listOf("Ahern"),
            host.prefs.loadRecentTeleportLocations(Grid.AGNI.key).map { it.regionName },
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun regionHealthBadgeStatusDotUsesSquareCornersInArtDecoAndCircularInLiquidGlass() {
        val outerBackdrop = Color(0xFFFF00FF)
        var activePack by mutableStateOf(LayoutPacks.RULE_RAIL)
        var observedLook: ResolvedLook? = null
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = activePack,
                ) {
                    observedLook = LocalLinkpointLook.current
                    Box(modifier = Modifier.background(outerBackdrop).padding(8.dp)) {
                        RegionHealthBadge(
                            health = MapTiles.RegionHealth.ONLINE,
                            testTag = "badge_shape_check",
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("badge_shape_check").assertIsDisplayed()
        assertEquals(RectangleShape, observedLook?.statusDotShape)

        val artDecoBitmap = captureBadgeBitmap(rootView, "badge_shape_check")
        val artDecoDotTop = ((artDecoBitmap.height - 8) / 2).coerceAtLeast(0)
        val artDecoDotCorner = Color(artDecoBitmap.getPixel(0, artDecoDotTop))
        assertTrue(
            "Art Deco RegionHealthBadge status dot must have 0dp sharp corners (top-left pixel must not be backdrop)",
            !colorsClose(artDecoDotCorner, outerBackdrop),
        )

        composeRule.runOnIdle { activePack = LayoutPacks.LIQUID_GLASS }
        val _ = composeRule.onNodeWithTag("badge_shape_check").assertIsDisplayed()
        assertEquals(CircleShape, observedLook?.statusDotShape)

        val liquidGlassBitmap = captureBadgeBitmap(rootView, "badge_shape_check")
        val lgDotTop = ((liquidGlassBitmap.height - 8) / 2).coerceAtLeast(0)
        val lgDotCorner = Color(liquidGlassBitmap.getPixel(0, lgDotTop))
        val lgDotCenter = Color(liquidGlassBitmap.getPixel(4, (lgDotTop + 4).coerceAtMost(liquidGlassBitmap.height - 1)))
        assertTrue(
            "Liquid Glass RegionHealthBadge status dot must keep circular corners (top-left pixel stays backdrop)",
            colorsClose(lgDotCorner, outerBackdrop),
        )
        assertTrue(
            "Liquid Glass RegionHealthBadge status dot center must be filled",
            !colorsClose(lgDotCenter, outerBackdrop),
        )
    }

    private fun colorsClose(a: Color, b: Color, tolerance: Float = 0.05f): Boolean = abs(a.red - b.red) <= tolerance &&
        abs(a.green - b.green) <= tolerance &&
        abs(a.blue - b.blue) <= tolerance

    private fun captureBadgeBitmap(rootView: View, tag: String): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    @Test
    fun worldMapTileRendersOnlineStatusAndMetadataBadgesWhenZoomedIn() {
        val ahernBlock = block(1000, 1000, "Ahern", access = 13, agents = 14)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(200.dp)) {
                    WorldMapTile(
                        spec = WorldMapTileSpec(
                            gx = 1000,
                            gy = 1000,
                            topLeftX = 0,
                            topLeftY = 0,
                            isCurrent = true,
                            block = ahernBlock,
                            isOnline = true,
                            tileUrl = null,
                            tileRegionName = "Ahern",
                            resolvedAccess = 13,
                        ),
                        tileDp = 140.dp,
                        tileSizePx = 140f,
                        regionHandle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
                        regionGridX = 1000,
                        regionGridY = 1000,
                        worldZoomLevel = 1,
                        tileSpan = 1,
                        localTerrainTile = null,
                        onSelectTile = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("map_tile_1000_1000")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("Ahern, grid 1000, 1000, current region, General, 14 residents")
        val _ = composeRule.onNodeWithTag("map_tile_status_1000_1000", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("ONLINE", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_tile_metadata_1000_1000", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("General · 14 residents")
        composeRule.onNodeWithText("FULL", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun worldMapTileBadgeThresholdsScaleWithFontScale() {
        // 1.0x keeps the historic declutter thresholds.
        assertEquals(64f, worldMapTileBadgeMinSizePx(WORLD_MAP_TILE_HEADER_MIN_SIZE_PX, 1.0f), 0.001f)
        assertEquals(96f, worldMapTileBadgeMinSizePx(WORLD_MAP_TILE_METADATA_MIN_SIZE_PX, 1.0f), 0.001f)
        // At fontScale 2.0x a 112px catalog tile no longer fits the ONLINE
        // pill whole, so both badges declutter instead of ellipsizing.
        assertEquals(128f, worldMapTileBadgeMinSizePx(WORLD_MAP_TILE_HEADER_MIN_SIZE_PX, 2.0f), 0.001f)
        assertEquals(192f, worldMapTileBadgeMinSizePx(WORLD_MAP_TILE_METADATA_MIN_SIZE_PX, 2.0f), 0.001f)
        assertTrue(112f < worldMapTileBadgeMinSizePx(WORLD_MAP_TILE_HEADER_MIN_SIZE_PX, 2.0f))
        // Sub-1.0 scales never shrink the threshold; extreme scales cap.
        assertEquals(64f, worldMapTileBadgeMinSizePx(WORLD_MAP_TILE_HEADER_MIN_SIZE_PX, 0.85f), 0.001f)
        assertEquals(160f, worldMapTileBadgeMinSizePx(WORLD_MAP_TILE_HEADER_MIN_SIZE_PX, 3.0f), 0.001f)
    }

    @Test
    fun worldMapTileOmitsFabricatedResidentCountAndHidesMetadataBelowZoomThreshold() {
        val morrisBlock = block(1001, 1000, "Morris", access = 21, agents = 3)
        val tinyBlock = block(1002, 1000, "TinySim", access = 42, agents = 9)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    Box(modifier = Modifier.size(160.dp)) {
                        WorldMapTile(
                            spec = WorldMapTileSpec(
                                gx = 1000,
                                gy = 1000,
                                topLeftX = 0,
                                topLeftY = 0,
                                isCurrent = true,
                                block = null,
                                isOnline = true,
                                tileUrl = null,
                                tileRegionName = "Ahern",
                                resolvedAccess = 13,
                            ),
                            tileDp = 140.dp,
                            tileSizePx = 140f,
                            regionHandle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
                            regionGridX = 1000,
                            regionGridY = 1000,
                            worldZoomLevel = 1,
                            tileSpan = 1,
                            localTerrainTile = null,
                            onSelectTile = {},
                        )
                    }
                    Box(modifier = Modifier.size(100.dp)) {
                        WorldMapTile(
                            spec = WorldMapTileSpec(
                                gx = 1001,
                                gy = 1000,
                                topLeftX = 0,
                                topLeftY = 0,
                                isCurrent = false,
                                block = morrisBlock,
                                isOnline = true,
                                tileUrl = null,
                                tileRegionName = "Morris",
                                resolvedAccess = 21,
                            ),
                            tileDp = 80.dp,
                            tileSizePx = 80f,
                            regionHandle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
                            regionGridX = 1000,
                            regionGridY = 1000,
                            worldZoomLevel = 1,
                            tileSpan = 1,
                            localTerrainTile = null,
                            onSelectTile = {},
                        )
                    }
                    Box(modifier = Modifier.size(80.dp)) {
                        WorldMapTile(
                            spec = WorldMapTileSpec(
                                gx = 1002,
                                gy = 1000,
                                topLeftX = 0,
                                topLeftY = 0,
                                isCurrent = false,
                                block = tinyBlock,
                                isOnline = true,
                                tileUrl = null,
                                tileRegionName = "TinySim",
                                resolvedAccess = 42,
                            ),
                            tileDp = 56.dp,
                            tileSizePx = 56f,
                            regionHandle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
                            regionGridX = 1000,
                            regionGridY = 1000,
                            worldZoomLevel = 1,
                            tileSpan = 1,
                            localTerrainTile = null,
                            onSelectTile = {},
                        )
                    }
                }
            }
        }

        // Current region with null block shows rating only without fabricating "0 residents"
        val _ = composeRule.onNodeWithTag("map_tile_status_1000_1000", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_tile_metadata_1000_1000", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("General")
        composeRule.onNodeWithText("0 residents", substring = true, useUnmergedTree = true).assertDoesNotExist()

        // Below 96f zoom threshold hides bottom metadata badge while preserving top header badge
        val _ = composeRule.onNodeWithTag("map_tile_status_1001_1000", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("map_tile_metadata_1001_1000", useUnmergedTree = true).assertDoesNotExist()

        // Below 64f hides both badges
        composeRule.onNodeWithTag("map_tile_status_1002_1000", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("map_tile_metadata_1002_1000", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun worldMapTileRendersNamedOfflineRegionWithOfflinePillWithoutFullOrWaterFallback() {
        val offlineBlock = block(1000, 1000, "DownSim", access = 254, agents = 0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(200.dp)) {
                    WorldMapTile(
                        spec = WorldMapTileSpec(
                            gx = 1000,
                            gy = 1000,
                            topLeftX = 0,
                            topLeftY = 0,
                            isCurrent = false,
                            block = offlineBlock,
                            isOnline = false,
                            tileUrl = null,
                            tileRegionName = "DownSim",
                            resolvedAccess = 254,
                        ),
                        tileDp = 140.dp,
                        tileSizePx = 140f,
                        regionHandle = MapScreenAccessibility.regionHandleForGrid(1001, 1000),
                        regionGridX = 1001,
                        regionGridY = 1000,
                        worldZoomLevel = 1,
                        tileSpan = 1,
                        localTerrainTile = null,
                        onSelectTile = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("map_tile_1000_1000")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("DownSim, grid 1000, 1000, Offline")
        val _ = composeRule.onNodeWithText("DownSim", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_tile_status_1000_1000", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("OFFLINE", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("FULL", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("Offline / Water", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("map_tile_metadata_1000_1000", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun worldMapFloatingSearchBarClearButtonShowsWhenNonEmptyAndResetsDestination() {
        var destination by mutableStateOf("")
        val observedChanges = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapFloatingSearchBar(
                    destination = destination,
                    onDestinationChange = { updated ->
                        observedChanges += updated
                        destination = updated
                    },
                    parsedDestination = null,
                    isConnected = true,
                    isSearching = false,
                    onFind = {},
                    onImeSearch = {},
                )
            }
        }

        // Hidden when destination is empty
        composeRule.onNodeWithTag("map_search_clear_button").assertDoesNotExist()

        // Visible with >= 48dp touch target and localized content description when non-empty
        composeRule.runOnIdle { destination = "Ahern/128/128/30" }
        val _ = composeRule.onNodeWithTag("map_search_clear_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Clear search")
            .performClick()
        composeRule.waitForIdle()

        assertEquals("", destination)
        assertEquals(listOf(""), observedChanges)
        composeRule.onNodeWithTag("map_search_clear_button").assertDoesNotExist()
    }

    @Test
    fun worldMapTileBadgesRenderOnTerminalStandardAndHighContrast() {
        val ahernBlock = block(1000, 1000, "Ahern", access = 13, agents = 14)
        var highContrast by mutableStateOf(false)
        var observedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = highContrast,
            ) {
                observedLook = LocalLinkpointLook.current
                Box(modifier = Modifier.size(200.dp)) {
                    WorldMapTile(
                        spec = WorldMapTileSpec(
                            gx = 1000,
                            gy = 1000,
                            topLeftX = 0,
                            topLeftY = 0,
                            isCurrent = true,
                            block = ahernBlock,
                            isOnline = true,
                            tileUrl = null,
                            tileRegionName = "Ahern",
                            resolvedAccess = 13,
                        ),
                        tileDp = 140.dp,
                        tileSizePx = 140f,
                        regionHandle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
                        regionGridX = 1000,
                        regionGridY = 1000,
                        worldZoomLevel = 1,
                        tileSpan = 1,
                        localTerrainTile = null,
                        onSelectTile = {},
                    )
                }
            }
        }

        val standardLook = requireNotNull(observedLook)
        assertEquals(1.dp, standardLook.controlBorderWidth)
        assertEquals(1.0f, standardLook.hudOverlayBorderAlpha, 0.0001f)
        val _ = composeRule.onNodeWithTag("map_tile_1000_1000").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_tile_status_1000_1000", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("ONLINE", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_tile_metadata_1000_1000", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("General · 14 residents")

        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()

        val hcLook = requireNotNull(observedLook)
        assertEquals(2.dp, hcLook.controlBorderWidth)
        assertEquals(1.0f, hcLook.hudOverlayBorderAlpha, 0.0001f)
        val _ = composeRule.onNodeWithTag("map_tile_status_1000_1000", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_tile_metadata_1000_1000", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("General · 14 residents")
    }
}
