package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AccountMaturityState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.DecodedMapTile
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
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
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class MapTeleportRecoveryAndTileStatusComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val _ = composeRule.onNodeWithTag("teleport_recovery_severity_badge").assertIsDisplayed()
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
        val _ = composeRule.onNodeWithTag("teleport_recovery_severity_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_error_code").assertTextContains("REGION_FULL")
        val _ = composeRule.onNodeWithTag("map_inspector_scroll").assertIsDisplayed()

        val recoveryBounds = composeRule.onNodeWithTag("teleport_recovery_sheet").getUnclippedBoundsInRoot()
        val inspectorBounds = composeRule.onNodeWithTag("map_inspector_scroll").getUnclippedBoundsInRoot()
        assertTrue(
            "Two-pane recovery sheet (${recoveryBounds.bottom}) must mount above inspector (${inspectorBounds.top})",
            recoveryBounds.bottom <= inspectorBounds.top + 1.dp,
        )
    }

    @Test
    fun resolveTeleportRecoveryVisualStyleMapsWarningAndErrorCodes() {
        assertEquals(
            TeleportRecoveryVisualStyle(
                severity = TeleportRecoverySeverity.WARNING,
                icon = LinkpointIcons.Status.OfflineDisconnected,
            ),
            resolveTeleportRecoveryVisualStyle(formatTeleportRecoveryCode(TeleportMessages.CODE_NO_RESPONSE)),
        )
        assertEquals(
            TeleportRecoveryVisualStyle(
                severity = TeleportRecoverySeverity.WARNING,
                icon = LinkpointIcons.Status.OfflineDisconnected,
            ),
            resolveTeleportRecoveryVisualStyle("TRANSFER_TIMEOUT"),
        )
        assertEquals(
            TeleportRecoveryVisualStyle(
                severity = TeleportRecoverySeverity.WARNING,
                icon = LinkpointIcons.Avatar.People,
            ),
            resolveTeleportRecoveryVisualStyle(formatTeleportRecoveryCode(TeleportMessages.CODE_REGION_FULL)),
        )
        assertEquals(
            TeleportRecoveryVisualStyle(
                severity = TeleportRecoverySeverity.WARNING,
                icon = LinkpointIcons.Avatar.People,
            ),
            resolveTeleportRecoveryVisualStyle("REGION_FULL"),
        )
        assertEquals(
            TeleportRecoveryVisualStyle(
                severity = TeleportRecoverySeverity.ERROR,
                icon = LinkpointIcons.Status.Warning,
            ),
            resolveTeleportRecoveryVisualStyle(formatTeleportRecoveryCode(TeleportMessages.CODE_ACCESS_DENIED)),
        )
        assertEquals(
            TeleportRecoveryVisualStyle(
                severity = TeleportRecoverySeverity.ERROR,
                icon = LinkpointIcons.Status.Warning,
            ),
            resolveTeleportRecoveryVisualStyle(formatTeleportRecoveryCode(null)),
        )
        assertEquals(
            TeleportRecoveryVisualStyle(
                severity = TeleportRecoverySeverity.ERROR,
                icon = LinkpointIcons.Status.Warning,
            ),
            resolveTeleportRecoveryVisualStyle(formatTeleportRecoveryCode("   ")),
        )
        assertEquals(
            TeleportRecoveryVisualStyle(
                severity = TeleportRecoverySeverity.ERROR,
                icon = LinkpointIcons.Status.Warning,
            ),
            resolveTeleportRecoveryVisualStyle(null),
        )
    }

    @Test
    fun teleportRecoverySheetDisplaysSeverityBadgeAcrossWarningAndErrorCodes() {
        var reasonCode by mutableStateOf<String?>(TeleportMessages.CODE_NO_RESPONSE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TeleportRecoverySheet(
                    teleport = TeleportSessionState(
                        phase = TeleportPhase.FAILED,
                        destination = "Ahern (128, 128, 25)",
                        regionName = "Ahern",
                        reasonCode = reasonCode,
                        error = "Unable to complete transfer",
                        attemptId = 2L,
                    ),
                    accountMaturity = AccountMaturityState(),
                    hideLocation = false,
                    canSkipAndRetryLater = false,
                    onRetry = {},
                    onTeleportHome = {},
                    onDismiss = {},
                    onCancelAutoRetry = {},
                    onRaiseMaturityAndRetry = {},
                    onOpenMaturitySettings = {},
                    onSkipAndRetryLater = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_recovery_severity_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_error_code").assertTextContains("TRANSFER_TIMEOUT")
        val _ = composeRule.onNodeWithTag("teleport_recovery_target").assertIsDisplayed()

        composeRule.runOnUiThread { reasonCode = TeleportMessages.CODE_REGION_FULL }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_recovery_severity_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_error_code").assertTextContains("REGION_FULL")
        val _ = composeRule.onNodeWithTag("teleport_recovery_target").assertIsDisplayed()

        composeRule.runOnUiThread { reasonCode = TeleportMessages.CODE_ACCESS_DENIED }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_recovery_severity_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_error_code").assertTextContains("ACCESS_DENIED")
        val _ = composeRule.onNodeWithTag("teleport_recovery_target").assertIsDisplayed()

        composeRule.runOnUiThread { reasonCode = null }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_recovery_severity_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_error_code").assertTextContains("TRANSFER_FAILED")
        val _ = composeRule.onNodeWithTag("teleport_recovery_target").assertIsDisplayed()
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
    fun worldMapMiniStatusChipShowsNorthUpDrawNearbyAndFallbackNoticeOnlyOnUnavailable() {
        val drawDist = MutableStateFlow(128f)
        val nearby = MutableStateFlow(
            listOf(
                NearbyAvatar(
                    id = java.util.UUID.randomUUID(),
                    name = "Resident One",
                    x = 120,
                    y = 130,
                    z = 25,
                    distance = 10.0,
                ),
            ),
        )
        var tileStatus by mutableStateOf(WorldMapTileStatus.CDN_UNREACHABLE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapMiniStatusChip(
                    drawDistanceMetersFlow = drawDist,
                    nearbyFlow = nearby,
                    tileStatus = tileStatus,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_mini_status_line")
            .assertIsDisplayed()
            .assertTextContains("Minimap · north up · draw 128m · 1 nearby avatar")
        val _ = composeRule.onNodeWithTag("map_mini_tile_fallback_notice")
            .assertIsDisplayed()
            .assertTextContains("Tile CDN unreachable · grid fallback")

        // Hidden / water tile status clears the CDN unreachable fallback notice.
        composeRule.runOnUiThread { tileStatus = WorldMapTileStatus.HIDDEN }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_mini_status_line").assertIsDisplayed()
        composeRule.onNodeWithTag("map_mini_tile_fallback_notice").assertDoesNotExist()

        // Live tile keeps north-up status without fallback notice.
        composeRule.runOnUiThread { tileStatus = WorldMapTileStatus.LIVE }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_mini_status_line").assertIsDisplayed()
        composeRule.onNodeWithTag("map_mini_tile_fallback_notice").assertDoesNotExist()
    }

    @Test
    fun miniMapSubViewDisplaysTeleportRecoverySheetAbovePortraitFooter() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        seedConnectedRegion(host)
        host.setRlvaEnabled(false)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "mini")
        val attempt = host.session.startTeleportSession("Ahern", TeleportPresentationMode.BANNER_REMOTE).attemptId
        host.session.failTeleportSession(reason = "Region full", attemptId = attempt)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 390.dp, height = 720.dp)) {
                    MapScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("map_mini_view").assertIsDisplayed()
        val recoveryBounds = composeRule.onNodeWithTag("teleport_recovery_sheet")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("map_portrait_footer")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "TeleportRecoverySheet (${recoveryBounds.bottom}) must render above portrait footer (${footerBounds.top})",
            recoveryBounds.bottom <= footerBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("teleport_recovery_retry").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_home").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_dismiss").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertNull(host.session.teleportSession.value)
        composeRule.onNodeWithTag("teleport_recovery_sheet").assertDoesNotExist()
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
    fun compactPortraitMapOverlaysClearFloatingShellDockWithoutDoublePaddingWhenFooterVisible() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        seedConnectedRegion(host)

        val dockHeight = 72.dp
        val compactHeight = 340.dp
        val standardHeight = 640.dp
        var viewportHeight by mutableStateOf(standardHeight)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalShellOverlayInsets provides PaddingValues(bottom = dockHeight),
                    LocalReduceMotionPreference provides true,
                ) {
                    Box(Modifier.size(width = 390.dp, height = viewportHeight)) {
                        MapScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Standard portrait (>= 360dp): MapPortraitActionFooter owns shellOverlayBottomPadding,
        //    so teleport_recovery_sheet sits directly above map_portrait_footer with no double gap.
        val standardAttempt = host.session.startTeleportSession("Ahern", TeleportPresentationMode.BANNER_REMOTE).attemptId
        host.session.failTeleportSession(
            reason = "Destination region is full",
            reasonCode = TeleportMessages.CODE_REGION_FULL,
            attemptId = standardAttempt,
        )
        composeRule.waitForIdle()

        val standardRecoveryBounds = composeRule.onNodeWithTag("teleport_recovery_sheet")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val standardFooterBounds = composeRule.onNodeWithTag("map_portrait_footer")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Recovery sheet (${standardRecoveryBounds.bottom}) must sit above portrait footer (${standardFooterBounds.top})",
            standardRecoveryBounds.bottom <= standardFooterBounds.top + 1.dp,
        )
        val gapAboveFooter = standardFooterBounds.top - standardRecoveryBounds.bottom
        assertTrue(
            "Recovery sheet must not add duplicate dock padding above portrait footer (gap=$gapAboveFooter)",
            gapAboveFooter < dockHeight / 2,
        )

        // 2. Compact portrait (< 360dp): MapPortraitActionFooter hides, so teleport_recovery_sheet
        //    must clear the floating dock top edge without overlapping the top search bar.
        composeRule.runOnUiThread {
            viewportHeight = compactHeight
        }
        composeRule.waitForIdle()

        val compactDockTop = compactHeight - dockHeight
        composeRule.onNodeWithTag("map_portrait_footer").assertDoesNotExist()
        val compactRecoveryBounds = composeRule.onNodeWithTag("teleport_recovery_sheet")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val compactSearchBounds = composeRule.onNodeWithTag("map_floating_search_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Compact recovery sheet bottom (${compactRecoveryBounds.bottom}) must clear floating dock top ($compactDockTop)",
            compactRecoveryBounds.bottom <= compactDockTop + 1.dp,
        )
        assertTrue(
            "Compact recovery sheet top (${compactRecoveryBounds.top}) must not overlap search bar (${compactSearchBounds.bottom})",
            compactSearchBounds.bottom <= compactRecoveryBounds.top + 1.dp,
        )

        // Dismiss teleport failure so upper overlays own compact dock clearance.
        host.session.cancelTeleportSession()
        composeRule.waitForIdle()

        // 3. Expanded MapInspectorSheet clears floating dock top edge in compact portrait.
        composeRule.runOnUiThread {
            viewportHeight = standardHeight
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_inspector_handle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            viewportHeight = compactHeight
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("map_portrait_footer").assertDoesNotExist()
        val inspectorBounds = composeRule.onNodeWithTag("map_inspector_scroll")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inspectorHandleBounds = composeRule.onNodeWithTag("map_inspector_handle")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inspectorSearchBounds = composeRule.onNodeWithTag("map_floating_search_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Compact expanded inspector bottom (${inspectorBounds.bottom}) must clear floating dock top ($compactDockTop)",
            inspectorBounds.bottom <= compactDockTop + 1.dp,
        )
        assertTrue(
            "Compact expanded inspector handle top (${inspectorHandleBounds.top}) must not overlap search bar (${inspectorSearchBounds.bottom})",
            inspectorSearchBounds.bottom <= inspectorHandleBounds.top + 1.dp,
        )

        // 4. LinkpointSnackbarHost clears floating dock top edge in compact portrait when inspector collapses.
        val _ = composeRule.onNodeWithTag("map_inspector_handle").performClick()
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        try {
            val _ = composeRule.onNodeWithTag("world_map_canvas").performTouchInput {
                click(Offset(x = 12f, y = bottom - 12f))
            }
            composeRule.mainClock.advanceTimeBy(300L)

            val offlineWaterSuffix = app.getString(FeatureWorldToolsR.string.world_map_offline_water_unavailable, 0, 0)
                .substringAfter(")")
                .trim()
            val snackbarBounds = composeRule.onNodeWithText(offlineWaterSuffix, substring = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Compact portrait snackbar bottom (${snackbarBounds.bottom}) must clear floating dock top ($compactDockTop)",
                snackbarBounds.bottom <= compactDockTop + 1.dp,
            )
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }
}
