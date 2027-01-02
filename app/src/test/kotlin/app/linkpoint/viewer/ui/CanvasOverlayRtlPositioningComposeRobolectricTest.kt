package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.ParcelBudgetSeverity
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.shared.ProjectedScriptErrorBadge
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.PI
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CanvasOverlayRtlPositioningComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun projectedWorldLabelTargetsAlignToPhysicalScreenCoordinatesInRtl() {
        val avatarId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val objectId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val pinId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        var densityScale = 1f

        val xrayScreenX = 96f
        val xrayScreenY = 140f
        val budgetScreenX = 160f
        val budgetScreenY = 220f
        val pinScreenX = 120f
        val pinScreenY = 300f

        val labels = listOf(
            ProjectedWorldLabel(
                localId = 10L,
                kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                text = "Heavy Avatar",
                secondaryText = "6m",
                textColorArgb = 0xFFFFFFFF.toInt(),
                screenX = xrayScreenX,
                screenY = xrayScreenY,
                distanceMeters = 6f,
                avatarFullId = avatarId,
                arcScore = 150_000,
                complexitySeverity = AvatarComplexitySeverity.OVER_LIMIT,
                isJellyDoll = false,
            ),
            ProjectedWorldLabel(
                localId = 20L,
                kind = ProjectedWorldLabelKind.OBJECT_BUDGET,
                text = "Heavy Fountain",
                secondaryText = "42 LI",
                textColorArgb = ParcelBudgetSeverity.HIGH.badgeArgb,
                screenX = budgetScreenX,
                screenY = budgetScreenY,
                distanceMeters = 10f,
                objectFullId = objectId,
                budgetSeverity = ParcelBudgetSeverity.HIGH,
                budgetMetric = ParcelBudgetMetric.LAND_IMPACT,
                budgetMetricLabel = "42 LI",
            ),
            ProjectedWorldLabel(
                localId = 0L,
                kind = ProjectedWorldLabelKind.SPATIAL_PIN,
                text = "Photo Spot",
                secondaryText = "12m",
                screenX = pinScreenX,
                screenY = pinScreenY,
                distanceMeters = 12f,
                pinId = pinId,
                pinCategory = SpatialPinCategory.PHOTO_SPOT,
                pinColorArgb = SpatialPinColor.CYAN.argb,
            ),
        )

        composeRule.setContent {
            densityScale = LocalDensity.current.density
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(modifier = Modifier.size(500.dp, 500.dp)) {
                        ProjectedWorldLabelOverlay(
                            labelsFlow = MutableStateFlow(labels),
                            visible = true,
                            allowAvatarNames = true,
                            complexityXRayEnabled = true,
                            objectBudgetXRayEnabled = true,
                            onSelectXRayAvatar = {},
                            onSelectBudgetObject = {},
                            onSelectSpatialPin = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val touchSizePx = 48f * densityScale
        val halfTouchPx = touchSizePx * 0.5f
        val stemHeightPx = 16f * densityScale

        val xrayBounds = composeRule.onNodeWithTag("world_xray_arc_badge_$avatarId")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(xrayScreenX - halfTouchPx, xrayBounds.left.value * densityScale, 1f)
        assertEquals(xrayScreenY - touchSizePx, xrayBounds.top.value * densityScale, 1f)

        val budgetBounds = composeRule.onNodeWithTag("world_budget_badge_20")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(budgetScreenX - halfTouchPx, budgetBounds.left.value * densityScale, 1f)
        assertEquals(budgetScreenY - touchSizePx, budgetBounds.top.value * densityScale, 1f)

        val pinBounds = composeRule.onNodeWithTag("world_spatial_pin_badge_$pinId")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(pinScreenX - halfTouchPx, pinBounds.left.value * densityScale, 1f)
        assertEquals(pinScreenY - stemHeightPx - touchSizePx * 0.75f, pinBounds.top.value * densityScale, 1f)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun scriptErrorBadgeAlignsToPhysicalScreenCoordinatesInRtl() {
        val objectId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val screenX = 110f
        val screenY = 175f
        var densityScale = 1f

        val badgesFlow = MutableStateFlow(
            listOf(
                ProjectedScriptErrorBadge(
                    objectId = objectId,
                    objectName = "Faulty Turret",
                    errorCount = 3,
                    screenX = screenX,
                    screenY = screenY,
                    distanceMeters = 8f,
                ),
            ),
        )

        composeRule.setContent {
            densityScale = LocalDensity.current.density
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(modifier = Modifier.size(500.dp, 500.dp)) {
                        ProjectedScriptErrorOverlay(
                            badgesFlow = badgesFlow,
                            visible = true,
                            onSelectObject = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val halfTouchPx = 24f * densityScale
        val badgeBounds = composeRule.onNodeWithTag("world_script_error_badge_$objectId")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(screenX - halfTouchPx, badgeBounds.left.value * densityScale, 1f)
        assertEquals(screenY - halfTouchPx, badgeBounds.top.value * densityScale, 1f)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun soundRadarBlipHitTargetAlignsToPhysicalRingCoordinatesInRtl() {
        val sourceId = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val eastBlip = SoundRadarBlip(
            id = "east_chime",
            kind = SoundRadarBlipKind.OBJECT_SOUND,
            label = "Wind Chime",
            azimuthRad = (PI / 2.0).toFloat(),
            elevationRad = 0f,
            distanceMeters = 6f,
            intensity = 0.9f,
            sourceId = sourceId,
            mixerSourceKey = sourceId,
        )
        var densityScale = 1f

        composeRule.setContent {
            densityScale = LocalDensity.current.density
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(modifier = Modifier.size(480.dp, 480.dp)) {
                        SoundRadarOverlayContent(
                            blips = listOf(eastBlip),
                            hudTopClearance = 0.dp,
                            hudBottomClearance = 0.dp,
                            showRadarRing = true,
                            onSetSourceGain = { _, _ -> },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val canvasBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val blipBounds = composeRule.onNodeWithTag("sound_radar_blip_hit_$sourceId")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        val ringDiameterDp = canvasBounds.right.value - canvasBounds.left.value
        val ringCenterDp = ringDiameterDp * 0.5f
        val ringRadiusDp = (ringCenterDp - SOUND_RADAR_RING_INSET_DP).coerceAtLeast(16f)
        val expectedCenterDp = computeSoundRadarBlipCenterPx(
            azimuthRad = eastBlip.azimuthRad,
            ringCenter = Offset(ringCenterDp, ringCenterDp),
            ringRadiusPx = ringRadiusDp,
        )
        val expectedLeftPx = (canvasBounds.left.value + expectedCenterDp.x - SOUND_RADAR_BLIP_HIT_TARGET_DP * 0.5f) * densityScale
        val expectedTopPx = (canvasBounds.top.value + expectedCenterDp.y - SOUND_RADAR_BLIP_HIT_TARGET_DP * 0.5f) * densityScale

        assertEquals(expectedLeftPx, blipBounds.left.value * densityScale, 1f)
        assertEquals(expectedTopPx, blipBounds.top.value * densityScale, 1f)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun worldMapTileLayerKeepsWestToEastPhysicalOrderingInRtl() {
        val region = RegionInfo(
            name = "Center Sim",
            access = 13,
            handle = MapTiles.regionHandle(1000, 1000),
        )
        val viewport = WorldMapViewport(
            centerGridX = 1000.5f,
            centerGridY = 1000.5f,
            tileSizePx = 100f,
        )
        val canvasPx = 400
        val canvasSize = IntSize(canvasPx, canvasPx)
        val mapBlocks = mapOf(
            (999 to 1000) to MapBlockInfo(999, 1000, "West Sim", 13, 0L, 20, 1, Messages.NULL_UUID),
            (1000 to 1000) to MapBlockInfo(1000, 1000, "Center Sim", 13, 0L, 20, 2, Messages.NULL_UUID),
            (1001 to 1000) to MapBlockInfo(1001, 1000, "East Sim", 13, 0L, 20, 3, Messages.NULL_UUID),
        )
        var densityScale = 1f

        composeRule.setContent {
            densityScale = LocalDensity.current.density
            val canvasDp = with(LocalDensity.current) { canvasPx.toDp() }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(modifier = Modifier.size(canvasDp)) {
                        WorldMapTileLayer(
                            viewport = viewport,
                            canvasSize = canvasSize,
                            region = region,
                            mapBlocks = mapBlocks,
                            mapServerUrl = null,
                            localTerrainTile = null,
                            onSelectTile = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val westBounds = composeRule.onNodeWithTag("map_tile_999_1000").getUnclippedBoundsInRoot()
        val centerBounds = composeRule.onNodeWithTag("map_tile_1000_1000").getUnclippedBoundsInRoot()
        val eastBounds = composeRule.onNodeWithTag("map_tile_1001_1000").getUnclippedBoundsInRoot()

        val expectedWest = viewport.gridToScreen(999f, 1001f, canvasPx.toFloat(), canvasPx.toFloat())
        val expectedCenter = viewport.gridToScreen(1000f, 1001f, canvasPx.toFloat(), canvasPx.toFloat())
        val expectedEast = viewport.gridToScreen(1001f, 1001f, canvasPx.toFloat(), canvasPx.toFloat())

        assertEquals(expectedWest.x.roundToInt().toFloat(), westBounds.left.value * densityScale, 1f)
        assertEquals(expectedCenter.x.roundToInt().toFloat(), centerBounds.left.value * densityScale, 1f)
        assertEquals(expectedEast.x.roundToInt().toFloat(), eastBounds.left.value * densityScale, 1f)
        assertTrue(westBounds.left < centerBounds.left && centerBounds.left < eastBounds.left)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun worldMapLiveOverlayBadgeAndPhotoMemoryPinAlignToPhysicalGridCoordinatesInRtl() {
        val region = RegionInfo(
            name = "Center Sim",
            access = 13,
            handle = MapTiles.regionHandle(1000, 1000),
        )
        val viewport = WorldMapViewport(
            centerGridX = 1000.5f,
            centerGridY = 1000.5f,
            tileSizePx = 120f,
        )
        val canvasPx = 400
        val canvasSize = IntSize(canvasPx, canvasPx)
        // Place agent off-center (x = 40/256) so RTL mirroring would shift X dramatically if broken.
        val agentPos = Vec3(40f, 128f, 25f)
        val photoPin = WorldMapPhotoMemoryPin(
            gridX = 1001,
            gridY = 1000,
            regionName = "East Sim",
            representativeX = 64,
            representativeY = 128,
            representativeZ = 25,
            entries = listOf(
                SnapshotJournalEntry(
                    id = UUID.fromString("66666666-6666-4666-8666-666666666666"),
                    contentUri = "content://test/photo1",
                    fileName = "photo1.png",
                    format = "PNG",
                    is360Panorama = false,
                    capturedAtEpochMs = 1_700_000_000_000L,
                    regionName = "East Sim",
                    gridX = 1001,
                    gridY = 1000,
                ),
            ),
        )
        var densityScale = 1f
        var observedBadgeLayoutDirection: LayoutDirection? = null

        composeRule.setContent {
            densityScale = LocalDensity.current.density
            val canvasDp = with(LocalDensity.current) { canvasPx.toDp() }
            val agentPosState = remember { mutableStateOf<Vec3?>(agentPos) }
            val nearbyState = remember { mutableStateOf(emptyList<app.linkpoint.core.model.NearbyAvatar>()) }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(modifier = Modifier.size(canvasDp)) {
                        observedBadgeLayoutDirection = LocalLayoutDirection.current
                        WorldMapLiveOverlayContent(
                            viewport = viewport,
                            canvasSize = canvasSize,
                            region = region,
                            trackedFriend = null,
                            agentPosState = agentPosState,
                            nearbyState = nearbyState,
                            mapItems = emptyMap(),
                            displayTileSizePx = viewport.tileSizePx,
                            overlayLayers = WorldMapOverlayLayers.DEFAULT.copy(showPhotoMemories = true),
                            photoMemoryPins = listOf(photoPin),
                            onSelectPhotoMemoryPin = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(LayoutDirection.Rtl, observedBadgeLayoutDirection)

        val selfScreen = viewport.gridToScreen(
            1000f + agentPos.x / 256f,
            1000f + agentPos.y / 256f,
            canvasPx.toFloat(),
            canvasPx.toFloat(),
        )
        val badgeBounds = composeRule.onNodeWithTag("map_center_badge")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals((selfScreen.x - 18f).roundToInt().toFloat(), badgeBounds.left.value * densityScale, 1f)
        assertEquals((selfScreen.y + 18f).roundToInt().toFloat(), badgeBounds.top.value * densityScale, 1f)

        val photoScreen = viewport.gridToScreen(
            1001f + 64f / 256f,
            1000f + 128f / 256f,
            canvasPx.toFloat(),
            canvasPx.toFloat(),
        )
        val hitHalfPx = 24f * densityScale
        val photoBounds = composeRule.onNodeWithTag("world_map_photo_pin_1001_1000")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals((photoScreen.x - hitHalfPx).toInt().toFloat(), photoBounds.left.value * densityScale, 1f)
        assertEquals((photoScreen.y - hitHalfPx).toInt().toFloat(), photoBounds.top.value * densityScale, 1f)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun worldMapCanvasPanelPinsAlignToPhysicalGridCoordinatesInRtl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val region = RegionInfo(
            name = "Center Sim",
            access = 13,
            handle = MapTiles.regionHandle(1000, 1000),
        )
        val viewport = WorldMapViewport(
            centerGridX = 1000.5f,
            centerGridY = 1000.5f,
            tileSizePx = 100f,
        )
        val canvasPx = 420
        val landmarkId = UUID.fromString("77777777-7777-4777-8777-777777777777")
        val friendId = UUID.fromString("88888888-8888-4888-8888-888888888888")

        val trackedFriend = TrackedFriendLocation(
            friendId = friendId,
            friendName = "Ada",
            gridX = 999,
            gridY = 1000,
            localX = 64f,
            localY = 128f,
            status = TrackedFriendLocation.Status.LOCATED,
        )
        val landmark = ResolvedLandmark(
            itemId = landmarkId,
            assetId = null,
            name = "Gallery",
            description = "Art gallery landmark",
            regionName = "East Sim",
            gridX = 1001,
            gridY = 1000,
            localX = 64f,
            localY = 128f,
            localZ = 25f,
            regionHandle = MapTiles.regionHandle(1001, 1000),
            status = ResolvedLandmark.Status.RESOLVED,
            isFavorite = false,
        )
        val destinationTarget = MapTapResult.OnlineRegion(
            gridX = 1000,
            gridY = 1001,
            localX = 32f,
            localY = 128f,
            regionName = "North Sim",
            access = 13,
            regionHandle = MapTiles.regionHandle(1000, 1001),
        )

        val uiState = MapUiState(
            initialViewport = viewport,
            initialOverlayLayers = WorldMapOverlayLayers.DEFAULT,
        ).apply {
            canvasSize = IntSize(canvasPx, canvasPx)
            selectedTarget = destinationTarget
        }
        val visibleBounds = viewport.visibleGridBounds(canvasPx.toFloat(), canvasPx.toFloat(), paddingTiles = 1)
        var densityScale = 1f

        composeRule.setContent {
            densityScale = LocalDensity.current.density
            val canvasDp = with(LocalDensity.current) { canvasPx.toDp() }
            val snack = remember { SnackbarHostState() }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(modifier = Modifier.size(canvasDp)) {
                        WorldMapCanvasPanel(
                            host = host,
                            uiState = uiState,
                            modifier = Modifier.fillMaxSize(),
                            r = region,
                            mapServerUrl = null,
                            mapBlocks = emptyMap(),
                            mapBlocksLoading = false,
                            mapItems = emptyMap(),
                            trackedFriend = trackedFriend,
                            defaultTileSizePx = viewport.tileSizePx,
                            worldZoomLevel = 1,
                            onWorldZoomLevelChange = {},
                            onJumpGridXInputChange = {},
                            onJumpGridYInputChange = {},
                            tileSpan = 1,
                            effectiveViewport = viewport,
                            applyWorldZoom = {},
                            displayLandmarks = listOf(landmark),
                            visibleBounds = visibleBounds,
                            updateOverlayLayers = {},
                            localTerrainTile = null,
                            latestMapBlocks = emptyMap(),
                            latestRegion = region,
                            tierDefaults = DeviceTierDefaults.forTier(DeviceTier.STANDARD),
                            onDestinationChange = {},
                            onSelectTile = {},
                            snack = snack,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val actualCanvasPx = uiState.canvasSize
        val cw = actualCanvasPx.width.toFloat().coerceAtLeast(1f)
        val ch = actualCanvasPx.height.toFloat().coerceAtLeast(1f)

        val expectedBeacon = viewport.gridToScreen(999f + 64f / 256f, 1000f + 128f / 256f, cw, ch)
        val beaconBounds = composeRule.onNodeWithTag("map_friend_beacon")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals((expectedBeacon.x - 40f).roundToInt().toFloat(), beaconBounds.left.value * densityScale, 1f)
        assertEquals((expectedBeacon.y - 46f).roundToInt().toFloat(), beaconBounds.top.value * densityScale, 1f)

        val expectedLandmark = viewport.gridToScreen(1001f + 64f / 256f, 1000f + 128f / 256f, cw, ch)
        val landmarkBounds = composeRule.onNodeWithTag("map_landmark_pin_$landmarkId")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals((expectedLandmark.x - 14f).roundToInt().toFloat(), landmarkBounds.left.value * densityScale, 1f)
        assertEquals((expectedLandmark.y - 14f).roundToInt().toFloat(), landmarkBounds.top.value * densityScale, 1f)

        val expectedDest = viewport.gridToScreen(1000f + 32f / 256f, 1001f + 128f / 256f, cw, ch)
        val destBounds = composeRule.onNodeWithTag("map_destination_pin")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals((expectedDest.x - 40f).roundToInt().toFloat(), destBounds.left.value * densityScale, 1f)
        assertEquals((expectedDest.y - 46f).roundToInt().toFloat(), destBounds.top.value * densityScale, 1f)
    }
}
