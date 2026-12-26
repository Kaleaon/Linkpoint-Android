package app.linkpoint.viewer.ui

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.ResolvedLandmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class MapScreenRecompositionTest {
    private object EmptyApplier : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(
            index: Int,
            instance: Unit,
        ) = Unit

        override fun insertBottomUp(
            index: Int,
            instance: Unit,
        ) = Unit

        override fun remove(
            index: Int,
            count: Int,
        ) = Unit

        override fun move(
            from: Int,
            to: Int,
            count: Int,
        ) = Unit

        override fun onClear() = Unit
    }

    private object ImmediateFrameClock : MonotonicFrameClock {
        private var frameTimeNanos = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            frameTimeNanos += 16_000_000L
            return onFrame(frameTimeNanos)
        }
    }

    private fun startedLifecycleOwner(): LifecycleOwner = object : LifecycleOwner {
        private val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.STARTED
        }

        override val lifecycle: Lifecycle
            get() = registry
    }

    private fun TestScope.flushCompose() {
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
    }

    private fun readMapScreenSource(): String {
        val file =
            listOf(
                File("src/main/kotlin/app/linkpoint/viewer/ui/MapScreen.kt"),
                File("app/src/main/kotlin/app/linkpoint/viewer/ui/MapScreen.kt"),
            ).first { it.exists() }
        return file.readText()
    }

    private fun sampleRegion(): RegionInfo = RegionInfo(
        name = "Ahern",
        access = 13,
        handle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
    )

    private fun fullSpanViewport(): WorldMapViewport = WorldMapViewport(
        centerGridX = 1000.5f,
        centerGridY = 1000.5f,
        tileSizePx = WorldMapViewport.MIN_TILE_SIZE_PX,
    )

    @Composable
    private fun SkippableTileProbe(
        spec: WorldMapTileSpec,
        onTileComposed: (Int, Int) -> Unit,
    ) {
        onTileComposed(spec.gx, spec.gy)
    }

    @Test
    fun recompositionBenchmarkUnder50MovementAnd20NearbyUpdates() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val lifecycleOwner = startedLifecycleOwner()
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val region = sampleRegion()
        val viewport = fullSpanViewport()
        // Large canvas zoomed out so renderBounds spans full 25x25 = 625 tiles (MAX_RENDER_HALF_SPAN = 12)
        val canvasSize = IntSize(2200, 1600)
        val mapBlocks =
            mapOf(
                (1000 to 1000) to MapBlockInfo(
                    x = 1000,
                    y = 1000,
                    name = "Ahern",
                    access = 13,
                    regionFlags = 0L,
                    waterHeight = 20,
                    agents = 3,
                    mapImageId = Messages.NULL_UUID,
                ),
            )
        val agentPositionFlow = MutableStateFlow<Vec3?>(Vec3(128.0f, 128.0f, 25.0f))
        val nearbyFlow = MutableStateFlow<List<NearbyAvatar>>(emptyList())

        var tileLayerCompositions = 0
        var totalTileNodeCompositions = 0
        var liveOverlayCompositions = 0
        var inspectorBodyCompositions = 0
        var inspectorSubtitleCompositions = 0
        var miniNearbyBadgeCompositions = 0
        var lastSubtitle = ""
        var lastMiniCount = -1
        var capturedAgentPosState: State<Vec3?>? = null
        var capturedNearbyState: State<List<NearbyAvatar>>? = null

        val onSelectTile: (MapTapResult) -> Unit = {}

        try {
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    WorldMapTileLayer(
                        viewport = viewport,
                        canvasSize = canvasSize,
                        region = region,
                        mapBlocks = mapBlocks,
                        mapServerUrl = null,
                        localTerrainTile = null,
                        onSelectTile = onSelectTile,
                        onComposed = { tileLayerCompositions++ },
                        tileSlot = { spec ->
                            SkippableTileProbe(
                                spec = spec,
                                onTileComposed = { _, _ -> totalTileNodeCompositions++ },
                            )
                        },
                    )

                    WorldMapLiveOverlay(
                        viewport = viewport,
                        canvasSize = canvasSize,
                        region = region,
                        trackedFriend = null,
                        agentPositionFlow = agentPositionFlow,
                        nearbyFlow = nearbyFlow,
                        onComposed = { liveOverlayCompositions++ },
                        overlayContent = { agentPosState, nearbyState ->
                            // Store State handles without reading .value in composition (mirrors Canvas draw + Modifier.offset)
                            capturedAgentPosState = agentPosState
                            capturedNearbyState = nearbyState
                        },
                    )

                    // Inspector sheet body containing leaf MapInspectorSubtitle
                    inspectorBodyCompositions++
                    MapInspectorSubtitle(
                        selectedTarget = null,
                        region = region,
                        agentPositionFlow = agentPositionFlow,
                        onComposed = { inspectorSubtitleCompositions++ },
                        ratingLabel = { kind ->
                            when (kind) {
                                RegionRatingKind.GENERAL -> "General"
                                RegionRatingKind.MODERATE -> "Moderate"
                                RegionRatingKind.ADULT -> "Adult"
                                RegionRatingKind.OFFLINE -> "Offline"
                                RegionRatingKind.WATER -> "Water"
                                RegionRatingKind.UNKNOWN -> "Unknown"
                            }
                        },
                    ) { subtitle ->
                        lastSubtitle = subtitle
                    }

                    // Mini-Map nearby count leaf composable
                    MiniMapNearbyCountBadge(
                        nearbyFlow = nearbyFlow,
                        onComposed = { miniNearbyBadgeCompositions++ },
                    ) { count ->
                        lastMiniCount = count
                    }
                }
            }
            flushCompose()

            // Verify initial mount
            assertEquals("Initial WorldMapTileLayer composition count", 1, tileLayerCompositions)
            assertEquals("25x25 viewport must mount exactly 625 tiles", 625, totalTileNodeCompositions)
            assertEquals("Initial WorldMapLiveOverlay composition count", 1, liveOverlayCompositions)
            assertEquals("Initial inspector body composition count", 1, inspectorBodyCompositions)
            assertEquals("Initial MapInspectorSubtitle composition count", 1, inspectorSubtitleCompositions)
            assertEquals("Initial MiniMapNearbyCountBadge composition count", 1, miniNearbyBadgeCompositions)
            assertTrue("Initial subtitle must show (128, 128, 25)", lastSubtitle.contains("(128, 128, 25)"))
            assertEquals(0, lastMiniCount)

            // Emit 50 sub-meter agentPosition updates (0.05m step: 128.0 -> 130.5, crossing 129 and 130)
            for (step in 1..50) {
                agentPositionFlow.value = Vec3(128.0f + step * 0.05f, 128.0f, 25.0f)
                flushCompose()
            }

            // Emit 20 nearby avatar updates (1st changes count 0 -> 1; remaining 19 keep count = 1 while moving)
            for (step in 1..20) {
                nearbyFlow.value =
                    listOf(
                        NearbyAvatar(
                            id = UUID(0L, 1L),
                            name = "Resident One",
                            x = 128 + (step % 10),
                            y = 128,
                            z = 25,
                            distance = 5.0 + step * 0.25,
                        ),
                    )
                flushCompose()
            }

            val tileLayerRecompositions = tileLayerCompositions - 1
            val tileNodeRecompositions = totalTileNodeCompositions - 625
            val liveOverlayRecompositions = liveOverlayCompositions - 1
            val inspectorBodyRecompositions = inspectorBodyCompositions - 1
            val inspectorSubtitleRecompositions = inspectorSubtitleCompositions - 1
            val miniNearbyBadgeRecompositions = miniNearbyBadgeCompositions - 1

            assertEquals("WorldMapTileLayer must have 0 recompositions during movement and radar updates", 0, tileLayerRecompositions)
            assertEquals("All 625 tile nodes must be skipped during movement and radar updates", 0, tileNodeRecompositions)
            assertEquals("WorldMapLiveOverlay must have 0 recompositions (draw/layout phases only)", 0, liveOverlayRecompositions)
            assertEquals("Inspector sheet body must have 0 recompositions during movement", 0, inspectorBodyRecompositions)
            assertEquals(
                "MapInspectorSubtitle must only recompose on the 2 integer-meter boundary crossings (129, 130)",
                2,
                inspectorSubtitleRecompositions,
            )
            assertTrue("Final subtitle must reflect integer coordinates (130, 128, 25)", lastSubtitle.contains("(130, 128, 25)"))
            assertEquals(
                "MiniMapNearbyCountBadge must only recompose once when count changes 0 -> 1",
                1,
                miniNearbyBadgeRecompositions,
            )
            assertEquals(1, lastMiniCount)

            // Verify deferred draw/layout phase reads see the latest values
            val latestPos = capturedAgentPosState?.value
            assertEquals(130.5f, latestPos?.x ?: -1f, 0.001f)
            assertEquals(1, capturedNearbyState?.value?.size)
            assertEquals(128, capturedNearbyState?.value?.first()?.x)
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun tileLayerSkipsUnchangedTilesAndDoesNotRecomposeOnMovementOrNearby() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val lifecycleOwner = startedLifecycleOwner()
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val region = sampleRegion()
        val viewport = fullSpanViewport()
        val canvasSize = IntSize(2200, 1600)
        val agentPositionFlow = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
        val nearbyFlow = MutableStateFlow<List<NearbyAvatar>>(emptyList())
        var mapBlocks by mutableStateOf<Map<Pair<Int, Int>, MapBlockInfo>>(emptyMap())

        var tileLayerCompositions = 0
        val perTileCompositions = mutableMapOf<Pair<Int, Int>, Int>()
        val onSelectTile: (MapTapResult) -> Unit = {}

        try {
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    WorldMapTileLayer(
                        viewport = viewport,
                        canvasSize = canvasSize,
                        region = region,
                        mapBlocks = mapBlocks,
                        mapServerUrl = null,
                        localTerrainTile = null,
                        onSelectTile = onSelectTile,
                        onComposed = { tileLayerCompositions++ },
                        tileSlot = { spec ->
                            SkippableTileProbe(
                                spec = spec,
                                onTileComposed = { x, y ->
                                    perTileCompositions[x to y] = (perTileCompositions[x to y] ?: 0) + 1
                                },
                            )
                        },
                    )
                    WorldMapLiveOverlay(
                        viewport = viewport,
                        canvasSize = canvasSize,
                        region = region,
                        trackedFriend = null,
                        agentPositionFlow = agentPositionFlow,
                        nearbyFlow = nearbyFlow,
                        overlayContent = { _, _ -> },
                    )
                }
            }
            flushCompose()

            assertEquals(1, tileLayerCompositions)
            assertEquals(625, perTileCompositions.size)

            // Emit agentPosition and nearby changes while viewport and mapBlocks remain unchanged
            repeat(15) { i ->
                agentPositionFlow.value = Vec3(128f + i * 0.2f, 128f + i * 0.1f, 25f)
                nearbyFlow.value =
                    listOf(
                        NearbyAvatar(
                            id = UUID(0L, i.toLong() + 1L),
                            name = "Avatar $i",
                            x = 120 + i,
                            y = 130,
                            z = 25,
                            distance = 10.0,
                        ),
                    )
                flushCompose()
            }

            assertEquals(
                "WorldMapTileLayer must not recompose more than once when agentPosition or nearby emits",
                1,
                tileLayerCompositions,
            )

            // Updating a single tile in mapBlocks must recompose only that keyed tile and skip the other 624
            mapBlocks =
                mapOf(
                    (1001 to 1000) to MapBlockInfo(
                        x = 1001,
                        y = 1000,
                        name = "Neighbor East",
                        access = 21,
                        regionFlags = 0L,
                        waterHeight = 20,
                        agents = 5,
                        mapImageId = Messages.NULL_UUID,
                    ),
                )
            flushCompose()

            assertEquals("Updated tile (1001, 1000) should recompose once", 2, perTileCompositions[1001 to 1000])
            val unchangedTilesRecomposed = perTileCompositions.count { (coord, count) ->
                coord != (1001 to 1000) && count > 1
            }
            assertEquals("All 624 unchanged tiles must be skipped via key(gx, gy)", 0, unchangedTilesRecomposed)
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun mapScreenSourceEnforcesLayerIsolationAndDeferredStateReads() {
        val src = readMapScreenSource()
        val tileLayerIdx = src.indexOf("internal fun WorldMapTileLayer(")
        assertTrue("WorldMapTileLayer must be extracted in MapScreen.kt", tileLayerIdx > 0)

        val mapScreenStart = src.indexOf("fun MapScreen(host: ViewerHost)")
        assertTrue("MapScreen root must precede extracted composables", mapScreenStart in 0 until tileLayerIdx)
        val mapScreenRoot = src.substring(mapScreenStart, tileLayerIdx)

        assertFalse(
            "MapScreen root must not collect host.session.nearby",
            mapScreenRoot.contains("host.session.nearby.collectAsState()"),
        )
        assertFalse(
            "MapScreen root must not collect host.session.agentPosition",
            mapScreenRoot.contains("host.session.agentPosition.collectAsState()"),
        )
        assertTrue("MapScreen must delegate tile grid to WorldMapTileLayer", mapScreenRoot.contains("WorldMapTileLayer("))
        assertTrue(
            "MapScreen must derive tier defaults and tile bitmap cache reactively via rememberReactiveMapTierCacheState",
            mapScreenRoot.contains("rememberReactiveMapTierCacheState<ImageBitmap>("),
        )
        assertTrue(
            "MapScreen must pass tier defaults into WorldMapCanvasPanel",
            mapScreenRoot.contains("tierDefaults = tierDefaults"),
        )
        assertTrue(
            "WorldMapCanvasPanel must pass tier-scaled maxHalfSpan to WorldMapTileLayer",
            mapScreenRoot.contains("maxHalfSpan = tierDefaults.worldMapRenderHalfSpan"),
        )
        assertTrue("MapScreen must delegate live overlay to WorldMapLiveOverlay", mapScreenRoot.contains("WorldMapLiveOverlay("))
        assertTrue("MapScreen must delegate inspector subtitle to MapInspectorSubtitle", mapScreenRoot.contains("MapInspectorSubtitle("))
        assertTrue("MapScreen must delegate mini-map to MiniMapView", mapScreenRoot.contains("MiniMapView("))

        val tileLayerEnd = src.indexOf("internal fun WorldMapTile(")
        assertTrue("WorldMapTile must be extracted", tileLayerEnd > tileLayerIdx)
        val tileLayerBody = src.substring(tileLayerIdx, tileLayerEnd)
        assertTrue("WorldMapTileLayer must key each tile with key(gx, gy)", tileLayerBody.contains("key(gx, gy)"))
        assertTrue("WorldMapTileLayer must invoke WorldMapTile", tileLayerBody.contains("WorldMapTile("))

        val liveOverlayIdx = src.indexOf("private fun WorldMapLiveOverlayContent(")
        val subtitleIdx = src.indexOf("internal fun MapInspectorSubtitle(")
        assertTrue("WorldMapLiveOverlayContent must precede MapInspectorSubtitle", liveOverlayIdx in 0 until subtitleIdx)
        val liveOverlayBody = src.substring(liveOverlayIdx, subtitleIdx)
        val canvasIdx = liveOverlayBody.indexOf("Canvas(")
        val surfaceIdx = liveOverlayBody.indexOf("Surface(")
        val offsetIdx = liveOverlayBody.indexOf(".offset {")
        assertTrue("Canvas must precede YOU badge Surface", canvasIdx in 0 until surfaceIdx)
        assertTrue("YOU badge must use Modifier.offset lambda", offsetIdx > surfaceIdx)
        val betweenCanvasAndSurface = liveOverlayBody.substring(0, canvasIdx)
        assertFalse(
            "WorldMapLiveOverlayContent must not read agentPosState.value before Canvas draw lambda",
            betweenCanvasAndSurface.contains("agentPosState.value"),
        )
        assertFalse(
            "WorldMapLiveOverlayContent must not read nearbyState.value before Canvas draw lambda",
            betweenCanvasAndSurface.contains("nearbyState.value"),
        )
        val betweenSurfaceAndOffset = liveOverlayBody.substring(surfaceIdx, offsetIdx)
        assertFalse(
            "YOU badge must not read agentPosState.value before Modifier.offset lambda",
            betweenSurfaceAndOffset.contains("agentPosState.value"),
        )

        val miniMapIdx = src.indexOf("internal fun MiniMapView(")
        assertTrue("MapInspectorSubtitle must precede MiniMapView", miniMapIdx > subtitleIdx)
        val subtitleBody = src.substring(subtitleIdx, miniMapIdx)
        assertTrue("MapInspectorSubtitle must use derivedStateOf", subtitleBody.contains("derivedStateOf"))
    }

    @Test
    fun tileLayerRespectsDeviceTierHalfSpanCapOnConstrainedVsStandard() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val region = sampleRegion()
        val viewport = fullSpanViewport()
        val canvasSize = IntSize(2200, 1600)
        val constrainedHalfSpan = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED).worldMapRenderHalfSpan
        var maxHalfSpan by mutableStateOf(constrainedHalfSpan)
        val composedTiles = mutableSetOf<Pair<Int, Int>>()

        try {
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                composedTiles.clear()
                WorldMapTileLayer(
                    viewport = viewport,
                    canvasSize = canvasSize,
                    region = region,
                    mapBlocks = emptyMap(),
                    mapServerUrl = null,
                    localTerrainTile = null,
                    onSelectTile = {},
                    maxHalfSpan = maxHalfSpan,
                    tileSlot = { spec ->
                        composedTiles += spec.gx to spec.gy
                    },
                )
            }
            flushCompose()

            val expectedConstrainedCount = (2 * constrainedHalfSpan + 1) * (2 * constrainedHalfSpan + 1)
            assertEquals("CONSTRAINED tier must bound composed tiles to 13x13 = 169", 169, expectedConstrainedCount)
            assertEquals(expectedConstrainedCount, composedTiles.size)

            maxHalfSpan = DeviceTierDefaults.forTier(DeviceTier.STANDARD).worldMapRenderHalfSpan
            flushCompose()
            assertEquals("STANDARD tier must retain full 25x25 = 625 tile span", 625, composedTiles.size)
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
        }
    }

    @Test
    fun reactiveMapTierCacheStateTracksDeviceTierGridKeyAndTrimSignal() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val lifecycleOwner = startedLifecycleOwner()
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val gridKeyFlow = MutableStateFlow("grid-alpha")
        val deviceTierFlow = MutableStateFlow(DeviceTier.CONSTRAINED)
        val trimSignalFlow = MutableStateFlow(5L)
        var latestState: ReactiveMapTierCacheState<String>? = null

        try {
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    latestState = rememberReactiveMapTierCacheState(
                        activeGridCacheKeyFlow = gridKeyFlow,
                        deviceTierFlow = deviceTierFlow,
                        trimSignalFlow = trimSignalFlow,
                    )
                }
            }
            flushCompose()

            val initialState = checkNotNull(latestState)
            val constrainedDefaults = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
            assertEquals(DeviceTier.CONSTRAINED, initialState.deviceTier)
            assertEquals(constrainedDefaults, initialState.tierDefaults)
            assertEquals(constrainedDefaults.worldMapTileBitmapCacheEntries, initialState.tileBitmapCache.maxEntries)

            // Initial trim signal value must be dropped so newly cached tiles survive mount.
            initialState.tileBitmapCache.put("tile-1", "bmp-1")
            flushCompose()
            assertEquals(1, initialState.tileBitmapCache.size())

            // Emitting a trim signal clears the active tile cache in place.
            trimSignalFlow.value = 6L
            flushCompose()
            assertEquals(0, initialState.tileBitmapCache.size())

            // Changing deviceTier updates tierDefaults and recreates the tile bitmap cache with the new capacity.
            initialState.tileBitmapCache.put("tile-2", "bmp-2")
            deviceTierFlow.value = DeviceTier.STANDARD
            flushCompose()

            val standardState = checkNotNull(latestState)
            val standardDefaults = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
            assertEquals(DeviceTier.STANDARD, standardState.deviceTier)
            assertEquals(standardDefaults, standardState.tierDefaults)
            assertEquals(standardDefaults.worldMapTileBitmapCacheEntries, standardState.tileBitmapCache.maxEntries)
            assertTrue("Cache instance must be recreated when tier capacity changes", standardState.tileBitmapCache !== initialState.tileBitmapCache)
            assertEquals(0, standardState.tileBitmapCache.size())

            // Changing activeGridCacheKey also recreates the tile bitmap cache cleanly.
            standardState.tileBitmapCache.put("tile-3", "bmp-3")
            gridKeyFlow.value = "grid-beta"
            flushCompose()

            val switchedGridState = checkNotNull(latestState)
            assertTrue("Cache instance must be recreated when activeGridCacheKey changes", switchedGridState.tileBitmapCache !== standardState.tileBitmapCache)
            assertEquals(0, switchedGridState.tileBitmapCache.size())

            // Trim signal continues to clear the recreated cache instance.
            switchedGridState.tileBitmapCache.put("tile-4", "bmp-4")
            assertEquals(1, switchedGridState.tileBitmapCache.size())
            trimSignalFlow.value = 7L
            flushCompose()
            assertEquals(0, switchedGridState.tileBitmapCache.size())
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun unrelatedInventoryCrawlWavesTriggerZeroRootRecompositionsAndLeaveItemIndexUninitialized() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val lifecycleOwner = startedLifecycleOwner()
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val rootId = UUID(0L, 1L)
        val landmarksFolderId = UUID(0L, 2L)
        val favoritesFolderId = UUID(0L, 3L)
        val clutterFolderBase = 100L

        val folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            landmarksFolderId to InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1),
            favoritesFolderId to InventoryFolder(favoritesFolderId, rootId, "Favorites", 23, 1),
        )
        val initialItems = linkedMapOf<UUID, List<InventoryItem>>()
        val directLandmarks = (1..199).map { idx ->
            InventoryItem(
                id = UUID(1L, idx.toLong()),
                parentId = landmarksFolderId,
                name = "Landmark ${idx.toString().padStart(3, '0')}",
                assetType = 3,
                invType = 3,
                description = "Desc $idx",
                assetId = UUID(2L, idx.toLong()),
            )
        }
        val danglingFavLink = InventoryItem(
            id = UUID(3L, 1L),
            parentId = favoritesFolderId,
            name = "Dangling Favorite Link",
            assetType = 24,
            invType = 3,
            description = "Target not loaded",
            assetId = UUID(999L, 999L),
        )
        initialItems[landmarksFolderId] = directLandmarks
        initialItems[favoritesFolderId] = listOf(danglingFavLink)

        // Populate 5,000 non-landmark items across 50 folders (100 items per folder)
        for (wave in 1..50) {
            val fid = UUID(0L, clutterFolderBase + wave)
            folders[fid] = InventoryFolder(fid, rootId, "Objects $wave", 6, 1)
            initialItems[fid] = (1..100).map { j ->
                InventoryItem(
                    id = UUID(10_000L + wave, j.toLong()),
                    parentId = fid,
                    name = "Object $wave-$j",
                    assetType = 6,
                    invType = 6,
                    description = "",
                    assetId = UUID(20_000L + wave, j.toLong()),
                )
            }
        }

        val initialInventory = InventoryState(
            rootId = rootId,
            folders = folders,
            items = initialItems,
            loaded = folders.keys.toSet(),
        )
        assertFalse("Initial InventoryState must not initialize itemById", initialInventory.isItemByIdInitialized())

        val inventoryFlow = MutableStateFlow(initialInventory)
        val resolvedLandmarksFlow = MutableStateFlow<Map<UUID, ResolvedLandmark>>(emptyMap())
        val favoriteLandmarksFlow = MutableStateFlow(listOf(danglingFavLink))
        val allLandmarksFlow = MutableStateFlow(directLandmarks)

        var rootCompositions = 0
        var buildDisplayListCalls = 0
        var latestDisplayLandmarks: List<ResolvedLandmark> = emptyList()

        try {
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    rootCompositions++
                    val resolvedLandmarks by resolvedLandmarksFlow.collectAsStateWithLifecycle()
                    val favoriteLandmarks by favoriteLandmarksFlow.collectAsStateWithLifecycle()
                    val allLandmarks by allLandmarksFlow.collectAsStateWithLifecycle()
                    val displayLandmarks = remember(
                        resolvedLandmarks,
                        favoriteLandmarks,
                        allLandmarks,
                    ) {
                        buildDisplayListCalls++
                        WorldMapLandmarksLogic.buildDisplayList(
                            resolved = resolvedLandmarks,
                            favorites = favoriteLandmarks,
                            allLandmarks = allLandmarks,
                            inv = inventoryFlow.value,
                        )
                    }
                    latestDisplayLandmarks = displayLandmarks
                }
            }
            flushCompose()

            assertEquals("Initial root composition count must be 1", 1, rootCompositions)
            assertEquals("Initial buildDisplayList call count must be 1", 1, buildDisplayListCalls)
            assertEquals("Display list must include all 200 landmarks", 200, latestDisplayLandmarks.size)
            assertFalse(
                "Initial buildDisplayList with dangling favorite AT_LINK must not initialize itemById",
                inventoryFlow.value.isItemByIdInitialized(),
            )

            // Emit 50 unrelated non-landmark folder crawl waves
            for (wave in 1..50) {
                val extraFolderId = UUID(0L, 1_000L + wave)
                val extraItems = (1..20).map { j ->
                    InventoryItem(
                        id = UUID(50_000L + wave, j.toLong()),
                        parentId = extraFolderId,
                        name = "Crawled Texture $wave-$j",
                        assetType = 0,
                        invType = 0,
                        description = "",
                        assetId = UUID(60_000L + wave, j.toLong()),
                    )
                }
                val prev = inventoryFlow.value
                inventoryFlow.value = prev.copy(
                    folders = prev.folders + (extraFolderId to InventoryFolder(extraFolderId, rootId, "Crawl $wave", 0, 1)),
                    items = prev.items + (extraFolderId to extraItems),
                    loaded = prev.loaded + extraFolderId,
                )
                flushCompose()
            }

            assertEquals(
                "50 unrelated inventory crawl waves must cause 0 root recompositions",
                0,
                rootCompositions - 1,
            )
            assertEquals(
                "50 unrelated inventory crawl waves must cause 0 buildDisplayList rebuilds",
                0,
                buildDisplayListCalls - 1,
            )
            assertFalse(
                "InventoryState.itemById must remain uninitialized across all 50 crawl waves",
                inventoryFlow.value.isItemByIdInitialized(),
            )

            // Verify on-demand landmark lookup and mutability check also keep itemById uninitialized
            val currentInv = inventoryFlow.value
            val foundDangling = currentInv.findLandmarkItem(danglingFavLink.id)
            assertEquals(danglingFavLink.id, foundDangling?.id)
            assertTrue(PlacesUiLogic.canMutateLandmark(danglingFavLink, currentInv))
            assertFalse(
                "findLandmarkItem and canMutateLandmark must leave itemById uninitialized",
                currentInv.isItemByIdInitialized(),
            )
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
            Dispatchers.resetMain()
        }
    }
}
