package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.AccountMaturityState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.DecodedMapTile
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.crystal.TeleportModalSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class MapTeleportRecoveryAndTileStatusComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun seedConnectedRegion(host: app.linkpoint.viewer.ViewerHost) {
        host.session.cancelTeleportSession()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "world")
        val stateField = host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        (stateField.get(host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
        val regionField = host.session.javaClass.getDeclaredField("_region").apply { isAccessible = true }
        (regionField.get(host.session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Ahern",
            access = 13,
            handle = MapTiles.regionHandle(1000, 1000),
        )
    }

    private fun fakeBitmap(): Bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)

    private fun fakePngBytes(): ByteArray = MapTiles.encodePng(
        width = 16,
        height = 16,
        argb = IntArray(16 * 16) { 0xFF2E5B47.toInt() },
    )

    private fun createTileLoader(handler: (String) -> HttpResponse): MapTileLoader {
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = handler(url)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }
        return MapTileLoader(
            http = http,
            ioDispatcher = Dispatchers.Unconfined,
            decodeDispatcher = Dispatchers.Unconfined,
            bitmapDecoder = { _, _ -> DecodedMapTile(fakeBitmap(), byteSize = 512L) },
        )
    }

    @Test
    fun failedTeleportMountsInlineRecoverySheetAbovePortraitFooterWithoutOverlap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        seedConnectedRegion(host)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 390.dp, height = 844.dp)) {
                    MapScreen(host = host)
                }
            }
        }

        runBlocking {
            handleMapTeleportRequest(
                session = host.session,
                dest = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25),
                disconnectedMessage = "Disconnected",
                fallbackErrorMessage = "Destination region is full",
                onDisconnected = {},
                performTeleport = { throw IOException(TeleportMessages.CODE_NO_RESPONSE) },
            )
        }
        composeRule.waitForIdle()

        assertEquals(TeleportPhase.FAILED, host.session.teleportSession.value?.phase)
        val _ = composeRule.onNodeWithTag("teleport_recovery_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_portrait_footer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_floating_search_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_retry").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_home").assertIsDisplayed()

        val searchBounds = composeRule.onNodeWithTag("map_floating_search_bar").getUnclippedBoundsInRoot()
        val recoveryBounds = composeRule.onNodeWithTag("teleport_recovery_sheet").getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("map_portrait_footer").getUnclippedBoundsInRoot()
        assertTrue(
            "Recovery sheet (${recoveryBounds.bottom}) must sit directly above portrait footer (${footerBounds.top})",
            recoveryBounds.bottom <= footerBounds.top + 1.dp,
        )
        assertTrue(
            "Recovery sheet (${recoveryBounds.top}) must not overlap floating search bar (${searchBounds.bottom})",
            searchBounds.bottom <= recoveryBounds.top + 1.dp,
        )

        val _ = composeRule.onNodeWithTag("teleport_recovery_dismiss").performClick()
        composeRule.waitForIdle()
        assertNull(host.session.teleportSession.value)
        composeRule.onNodeWithTag("teleport_recovery_sheet").assertDoesNotExist()
    }

    @Test
    fun failedTeleportMountsInlineRecoverySheetAboveInspectorInTwoPaneMode() {
        RuntimeEnvironment.setQualifiers("w1024dp-h700dp-xhdpi")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        seedConnectedRegion(host)

        val expandedLayoutClass = WindowLayoutClass(
            widthDp = 1024f,
            heightDp = 700f,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowLayoutClass provides expandedLayoutClass) {
                    Box(Modifier.size(width = 1024.dp, height = 700.dp)) {
                        MapScreen(host = host)
                    }
                }
            }
        }

        val attempt = host.session.startTeleportSession("Morris", TeleportPresentationMode.BANNER_REMOTE).attemptId
        host.session.failTeleportSession(
            reason = "Region full",
            reasonCode = "REGION_FULL",
            attemptId = attempt,
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("teleport_recovery_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_error_code").assertTextContains("REGION_FULL")
        val _ = composeRule.onNodeWithTag("map_inspector_scroll").assertIsDisplayed()

        val recoveryBounds = composeRule.onNodeWithTag("teleport_recovery_sheet").getUnclippedBoundsInRoot()
        val inspectorBounds = composeRule.onNodeWithTag("map_inspector_scroll").getUnclippedBoundsInRoot()
        assertTrue(
            "Two-pane recovery sheet (${recoveryBounds.bottom}) must mount above inspector (${inspectorBounds.top})",
            recoveryBounds.bottom <= inspectorBounds.top + 1.dp,
        )
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun maturityRestrictedFailureTriggersMaturitySettingsCallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        seedConnectedRegion(host)
        val worldField = host.session.javaClass.getDeclaredField("worldState").apply { isAccessible = true }
        val worldState = checkNotNull(worldField.get(host.session))
        val maturityField = worldState.javaClass.getDeclaredField("_accountMaturity").apply { isAccessible = true }
        (maturityField.get(worldState) as MutableStateFlow<AccountMaturityState>).value = AccountMaturityState(
            current = MaturityRating.GENERAL,
            maxAllowed = MaturityRating.ADULT,
            canUpdate = true,
        )
        var openedMaturitySettings = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 390.dp, height = 844.dp)) {
                    MapScreen(
                        host = host,
                        onOpenMaturitySettings = { openedMaturitySettings = true },
                    )
                }
            }
        }

        val attempt = host.session.startTeleportSession("Adult Island", TeleportPresentationMode.BANNER_REMOTE).attemptId
        host.session.failTeleportSession(
            reason = "Region requires Adult maturity",
            reasonCode = TeleportMessages.CODE_MATURITY_RESTRICTED,
            attemptId = attempt,
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("teleport_recovery_raise_maturity").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_maturity_settings")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertTrue("Expected onOpenMaturitySettings callback to fire", openedMaturitySettings)
        assertEquals(SETTINGS_MATURITY_PANEL_KEY, host.openSettingsTargetKey.value)
        assertTrue(host.openSettingsRequested.value)
        assertNull(host.session.teleportSession.value)
    }

    @Test
    fun rootSuppressionHidesFloatingBannerOnMapAndResumesOnOtherTabs() {
        assertTrue(shouldSuppressFloatingTeleportError(NavDestination.MAP, null))
        assertTrue(shouldSuppressFloatingTeleportError(NavDestination.MORE, MoreScreen.PLACES.name))
        assertTrue(shouldSuppressFloatingTeleportError(NavDestination.MORE, "TELEPORT"))
        assertFalse(shouldSuppressFloatingTeleportError(NavDestination.MORE, null))
        assertFalse(shouldSuppressFloatingTeleportError(NavDestination.WORLD, null))
        assertFalse(shouldSuppressFloatingTeleportError(NavDestination.CHAT, null))

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        seedConnectedRegion(host)
        val attempt = host.session.startTeleportSession("Bay City", TeleportPresentationMode.BANNER_REMOTE).attemptId
        host.session.failTeleportSession(
            reason = "Teleport timed out",
            reasonCode = TeleportMessages.CODE_NO_RESPONSE,
            attemptId = attempt,
        )

        var destination by mutableStateOf(NavDestination.MAP)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    TeleportModalSheet(
                        session = host.session,
                        modifier = Modifier.align(Alignment.TopCenter),
                        suppressErrorBanner = shouldSuppressFloatingTeleportError(
                            currentDestination = destination,
                            activeMoreSubscreen = null,
                        ),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("teleport_status_banner").assertDoesNotExist()

        composeRule.runOnUiThread { destination = NavDestination.CHAT }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_status_banner").assertIsDisplayed()
    }

    @Test
    fun worldMapTileStatusPillTracksLiveAndCdnUnreachableWithoutFlashingOn404Water() {
        assertEquals(WorldMapTileStatus.HIDDEN, resolveWorldMapTileStatus(emptyList()))
        assertEquals(
            WorldMapTileStatus.HIDDEN,
            resolveWorldMapTileStatus(
                listOf(
                    VisibleTileOutcome(MapTileLoadState.NOT_FOUND, isOnlineRegion = false),
                    VisibleTileOutcome(MapTileLoadState.NOT_FOUND, isOnlineRegion = true),
                ),
            ),
        )
        assertEquals(
            WorldMapTileStatus.LIVE,
            resolveWorldMapTileStatus(
                listOf(
                    VisibleTileOutcome(MapTileLoadState.LOADED, isOnlineRegion = true),
                    VisibleTileOutcome(MapTileLoadState.NOT_FOUND, isOnlineRegion = false),
                ),
            ),
        )
        assertEquals(
            WorldMapTileStatus.CDN_UNREACHABLE,
            resolveWorldMapTileStatus(
                listOf(
                    VisibleTileOutcome(MapTileLoadState.LOADED, isOnlineRegion = true),
                    VisibleTileOutcome(MapTileLoadState.UNAVAILABLE, isOnlineRegion = true),
                ),
            ),
        )

        val pngBytes = fakePngBytes()
        var cdnReachable by mutableStateOf(true)
        val loader = createTileLoader { url ->
            when {
                url.contains("1001-1000") -> HttpResponse(404, ByteArray(0))
                cdnReachable -> HttpResponse(200, pngBytes)
                else -> HttpResponse(503, ByteArray(0))
            }
        }

        var urlSuffix by mutableStateOf("v1")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val outcomes = remember { mutableStateMapOf<String, VisibleTileOutcome>() }
                val status by remember(outcomes) {
                    derivedStateOf { resolveWorldMapTileStatus(outcomes.values) }
                }
                Column {
                    MapTileImage(
                        tileUrl = "https://map.secondlife.com/map-1-1000-1000-$urlSuffix.jpg",
                        mapTileLoader = loader,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(32.dp),
                        onLoadStateChange = { state ->
                            outcomes["online"] = VisibleTileOutcome(state, isOnlineRegion = true)
                        },
                    )
                    MapTileImage(
                        tileUrl = "https://map.secondlife.com/map-1-1001-1000-$urlSuffix.jpg",
                        mapTileLoader = loader,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(32.dp),
                        onLoadStateChange = { state ->
                            outcomes["water"] = VisibleTileOutcome(state, isOnlineRegion = false)
                        },
                    )
                    WorldMapTileStatusPill(status = status, zoomLevel = 1)
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_tile_status_pill")
            .assertIsDisplayed()
            .assertTextContains("Live SL map tile · z1")

        // Simulate CDN outage on next tile request (water tile still returns 404, online tile returns 503).
        composeRule.runOnUiThread {
            cdnReachable = false
            urlSuffix = "v2"
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_tile_status_pill")
            .assertIsDisplayed()
            .assertTextContains("Tile CDN unreachable · grid fallback")
    }

    @Test
    fun miniMapViewShowsNorthUpStatusAndFallbackNoticeOnlyOnUnavailable() {
        val pngBytes = fakePngBytes()
        var responseCode by mutableIntStateOf(503)
        val loader = createTileLoader { _ ->
            if (responseCode == 200) HttpResponse(200, pngBytes) else HttpResponse(responseCode, ByteArray(0))
        }
        var mapServerUrl by mutableStateOf("https://map.secondlife.com/v1")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MiniMapView(
                    availW = 390.dp,
                    region = RegionInfo(
                        name = "Ahern",
                        access = 13,
                        handle = MapTiles.regionHandle(1000, 1000),
                    ),
                    mapServerUrl = mapServerUrl,
                    localTerrainTile = null,
                    agentPositionFlow = remember { MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f)) },
                    nearbyFlow = remember { MutableStateFlow<List<NearbyAvatar>>(emptyList()) },
                    snack = remember { SnackbarHostState() },
                    onRecenter = {},
                    onTeleportHome = {},
                    onBookmark = {},
                    mapTileLoader = loader,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_mini_status_line")
            .assertIsDisplayed()
            .assertTextContains("Minimap · north up")
        val _ = composeRule.onNodeWithTag("map_mini_tile_fallback_notice")
            .assertIsDisplayed()
            .assertTextContains("Tile CDN unreachable · grid fallback")

        // 404 water tile must clear the CDN unreachable fallback notice.
        composeRule.runOnUiThread {
            responseCode = 404
            mapServerUrl = "https://map.secondlife.com/v2"
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_mini_status_line").assertIsDisplayed()
        composeRule.onNodeWithTag("map_mini_tile_fallback_notice").assertDoesNotExist()

        // 200 live tile keeps north-up status without fallback notice.
        composeRule.runOnUiThread {
            responseCode = 200
            mapServerUrl = "https://map.secondlife.com/v3"
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_mini_status_line").assertIsDisplayed()
        composeRule.onNodeWithTag("map_mini_tile_fallback_notice").assertDoesNotExist()
    }

    @Test
    fun worldMapTileStatusPillInheritsSharpLookGeometryInBrutalistAndRoundedInDefault() {
        var layout by mutableStateOf(LayoutPacks.BRUTALIST)
        var status by mutableStateOf(WorldMapTileStatus.LIVE)
        var observedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layout,
            ) {
                observedLook = LocalLinkpointLook.current
                WorldMapTileStatusPill(status = status, zoomLevel = 2)
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_tile_status_pill")
            .assertIsDisplayed()
            .assertTextContains("Live SL map tile · z2")
        val brutalistLook = requireNotNull(observedLook)
        assertEquals(RectangleShape, brutalistLook.badgeShape)
        assertEquals(RectangleShape, brutalistLook.hudStatusIndicatorShape)

        composeRule.runOnUiThread {
            status = WorldMapTileStatus.CDN_UNREACHABLE
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_tile_status_pill")
            .assertIsDisplayed()
            .assertTextContains("Tile CDN unreachable · grid fallback")

        composeRule.runOnUiThread {
            layout = LayoutPacks.DEFAULT
            status = WorldMapTileStatus.LIVE
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_tile_status_pill")
            .assertIsDisplayed()
            .assertTextContains("Live SL map tile · z2")
        val defaultLook = requireNotNull(observedLook)
        assertTrue(
            "Default layout badgeShape must remain rounded, got ${defaultLook.badgeShape}",
            defaultLook.badgeShape is RoundedCornerShape,
        )
        assertEquals(CircleShape, defaultLook.hudStatusIndicatorShape)
    }

    @Test
    fun compactPortraitRecoverySheetClearsFloatingDockWithoutClippingSearchBar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        seedConnectedRegion(host)
        val viewportHeight = 340.dp
        val dockBottomInset = 72.dp
        val dockTopEdge = viewportHeight - dockBottomInset

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalShellOverlayInsets provides PaddingValues(bottom = dockBottomInset),
                ) {
                    Box(Modifier.size(width = 390.dp, height = viewportHeight)) {
                        MapScreen(host = host)
                    }
                }
            }
        }

        val attempt = host.session.startTeleportSession("Ahern", TeleportPresentationMode.BANNER_REMOTE).attemptId
        host.session.failTeleportSession(
            reason = "Destination region is full",
            reasonCode = "REGION_FULL",
            attemptId = attempt,
        )
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("map_portrait_footer").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("teleport_recovery_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_floating_search_bar").assertIsDisplayed()

        val searchBounds = composeRule.onNodeWithTag("map_floating_search_bar").getUnclippedBoundsInRoot()
        val recoveryBounds = composeRule.onNodeWithTag("teleport_recovery_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact recovery sheet bottom (${recoveryBounds.bottom}) must clear floating dock top edge ($dockTopEdge)",
            recoveryBounds.bottom <= dockTopEdge + 1.dp,
        )
        assertTrue(
            "Compact recovery sheet top (${recoveryBounds.top}) must not clip floating search bar (${searchBounds.bottom})",
            searchBounds.bottom <= recoveryBounds.top + 1.dp,
        )
    }

    @Test
    fun compactPortraitExpandedInspectorAndSnackbarClearFloatingDock() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        seedConnectedRegion(host)
        val compactHeight = 340.dp
        val dockBottomInset = 72.dp
        val dockTopEdge = compactHeight - dockBottomInset
        var viewportHeight by mutableStateOf(420.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalShellOverlayInsets provides PaddingValues(bottom = dockBottomInset),
                ) {
                    Box(Modifier.size(width = 390.dp, height = viewportHeight)) {
                        MapScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Expand inspector while portrait bottom chrome is visible, then enter compact height (< 360dp).
        val _ = composeRule.onNodeWithTag("map_inspector_handle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_inspector_scroll").assertIsDisplayed()

        composeRule.runOnUiThread {
            viewportHeight = compactHeight
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("map_portrait_footer").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("map_inspector_scroll").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_floating_search_bar").assertIsDisplayed()

        val searchBounds = composeRule.onNodeWithTag("map_floating_search_bar").getUnclippedBoundsInRoot()
        val handleBounds = composeRule.onNodeWithTag("map_inspector_handle").getUnclippedBoundsInRoot()
        val inspectorBounds = composeRule.onNodeWithTag("map_inspector_scroll").getUnclippedBoundsInRoot()
        assertTrue(
            "Expanded inspector bottom (${inspectorBounds.bottom}) must clear floating dock top edge ($dockTopEdge)",
            inspectorBounds.bottom <= dockTopEdge + 1.dp,
        )
        assertTrue(
            "Expanded inspector handle top (${handleBounds.top}) must not clip floating search bar (${searchBounds.bottom})",
            searchBounds.bottom <= handleBounds.top + 1.dp,
        )

        // Trigger LinkpointSnackbarHost via Copy SLurl and verify the snackbar clears the floating dock.
        val _ = composeRule.onNodeWithTag("map_share_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_copy_slurl").performClick()
        composeRule.waitForIdle()

        val snackbarNode = composeRule.onNodeWithText("Copied SLurl", substring = true)
        val _ = snackbarNode.assertIsDisplayed()
        val snackbarBounds = snackbarNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Compact portrait snackbar bottom (${snackbarBounds.bottom}) must clear floating dock top edge ($dockTopEdge)",
            snackbarBounds.bottom <= dockTopEdge + 1.dp,
        )
    }

    @Test
    fun standardPortraitRecoverySheetAboveFooterHasNoDoubleDockPadding() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        seedConnectedRegion(host)
        val viewportHeight = 480.dp
        val dockBottomInset = 72.dp
        val dockTopEdge = viewportHeight - dockBottomInset

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalShellOverlayInsets provides PaddingValues(bottom = dockBottomInset),
                ) {
                    Box(Modifier.size(width = 390.dp, height = viewportHeight)) {
                        MapScreen(host = host)
                    }
                }
            }
        }

        val attempt = host.session.startTeleportSession("Ahern", TeleportPresentationMode.BANNER_REMOTE).attemptId
        host.session.failTeleportSession(
            reason = "Destination region is full",
            reasonCode = "REGION_FULL",
            attemptId = attempt,
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("map_portrait_footer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_sheet").assertIsDisplayed()

        val recoveryBounds = composeRule.onNodeWithTag("teleport_recovery_sheet").getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("map_portrait_footer").getUnclippedBoundsInRoot()
        val bookmarkBounds = composeRule.onNodeWithTag("map_create_landmark_button").getUnclippedBoundsInRoot()

        assertTrue(
            "Recovery sheet (${recoveryBounds.bottom}) must sit directly above portrait footer (${footerBounds.top})",
            recoveryBounds.bottom <= footerBounds.top + 1.dp,
        )
        val gapAboveFooter = footerBounds.top - recoveryBounds.bottom
        assertTrue(
            "Recovery sheet must not add duplicate dock padding above portrait footer; gap was $gapAboveFooter",
            gapAboveFooter < 32.dp,
        )
        assertTrue(
            "Portrait footer actions (${bookmarkBounds.bottom}) must clear floating dock top edge ($dockTopEdge)",
            bookmarkBounds.bottom <= dockTopEdge + 1.dp,
        )
    }
}
