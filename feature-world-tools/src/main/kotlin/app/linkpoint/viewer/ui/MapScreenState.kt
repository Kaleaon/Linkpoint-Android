package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AccountMaturityState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.PlacesInventorySnapshot
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.MapItemInfo
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.ContiguousRoute
import app.linkpoint.core.tools.ExplorationContinents
import app.linkpoint.core.tools.ExplorationProgressSummary
import app.linkpoint.core.tools.LocalCoordinates
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.RouteGuidance
import app.linkpoint.core.tools.RoutePlanResult
import app.linkpoint.core.tools.RouteUnreachableReason
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.tools.WorldMapRoutePlanner
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.VisitedRegionRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal class MapScreenState(
    val uiState: MapUiState,
    val isConnected: Boolean,
    val disconnectedMsg: String,
    val teleportHistory: TeleportHistoryState,
    val mapServerUrl: String?,
    val mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    val mapBlocksFetchedAtMs: Long,
    val mapBlocksLoading: Boolean,
    val mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    val placesSnapshot: PlacesInventorySnapshot,
    val activeBeacon: WorldBeacon?,
    val trackedFriend: TrackedFriendLocation?,
    val accountMaturity: AccountMaturityState,
    val activeContiguousRoute: ContiguousRoute?,
    val visitedRegionsList: List<VisitedRegionRecord>,
    val visitedRegionsMap: Map<Pair<Int, Int>, VisitedRegionRecord>,
    val explorationSummary: ExplorationProgressSummary,
    val canSkipAndRetryLater: Boolean,
    val activeTeleportFailure: TeleportSessionState?,
    val clipboard: Clipboard,
    val minTileSizePx: Float,
    val defaultTileSizePx: Float,
    val isMiniMap: Boolean,
    val worldZoomLevel: Int,
    val onWorldZoomLevelChange: (Int) -> Unit,
    val activeInspectorTab: String,
    val onActiveInspectorTabChange: (String) -> Unit,
    val isInspectorExpanded: Boolean,
    val onIsInspectorExpandedChange: (Boolean) -> Unit,
    val jumpGridXInput: String,
    val onJumpGridXInputChange: (String) -> Unit,
    val jumpGridYInput: String,
    val onJumpGridYInputChange: (String) -> Unit,
    val landmarkUnresolvedMsg: String,
    val landmarkReadOnlyMsg: String,
    val tileSpan: Int,
    val effectiveViewport: WorldMapViewport,
    val applyWorldZoom: (Float) -> Unit,
    val displayLandmarks: List<ResolvedLandmark>,
    val syncSelectedCoords: (Float, Float, Float) -> Unit,
    val selectSearchResult: (MapBlockInfo, SlurlDestination?) -> Unit,
    val triggerRegionSearch: (String, Boolean, SlurlDestination?) -> Unit,
    val visibleBounds: GridBounds,
    val updateOverlayLayers: ((WorldMapOverlayLayers) -> WorldMapOverlayLayers) -> Unit,
    val activeMapItemTypes: List<Int>,
    val localTerrainTile: ImageBitmap?,
    val latestMapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    val latestRegion: RegionInfo,
    val routeGuidance: RouteGuidance?,
    val clearActiveRoute: () -> Unit,
    val planContiguousRoute: (WorldMapSimInfoSnapshot) -> Unit,
    val worldMapDoubleTapTeleport: Boolean,
    val onSelectTile: (MapTapResult) -> Unit,
    val onDoubleTapTile: (MapTapResult) -> Unit,
    val parsedLocalCoords: LocalCoordinates?,
    val parsedDestination: SlurlDestination?,
    val applyLocalCoordinateJump: (LocalCoordinates) -> Unit,
    val openBookmarkDialog: () -> Unit,
    val triggerTeleport: () -> Unit,
)

@Composable
internal fun rememberMapScreenState(
    host: ViewerHost,
    context: Context,
    region: RegionInfo,
    suppressExplorationOverlays: Boolean,
    tileBitmapCache: MapTileBitmapLruCache<ImageBitmap>,
    destination: String,
    onDestinationChange: (String) -> Unit,
    scope: CoroutineScope,
    snack: SnackbarHostState,
): MapScreenState {
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    val teleportHistory by host.session.teleportHistory.collectAsStateWithLifecycle()
    val mapServerUrl by host.session.mapServerUrl.collectAsStateWithLifecycle()
    val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
    val mapBlocksFetchedAtMs by host.session.mapBlocksFetchedAtMs.collectAsStateWithLifecycle()
    val mapBlocksLoading by host.session.mapBlocksLoading.collectAsStateWithLifecycle()
    val mapItems by host.session.mapItems.collectAsStateWithLifecycle()
    val resolvedLandmarks by host.session.resolvedLandmarks.collectAsStateWithLifecycle()
    val favoriteLandmarks by host.session.favoriteLandmarks.collectAsStateWithLifecycle()
    val allLandmarks by host.session.allLandmarks.collectAsStateWithLifecycle()
    val placesSnapshot by host.session.placesInventorySnapshot.collectAsStateWithLifecycle()
    val activeBeacon by host.activeBeacon.collectAsStateWithLifecycle()
    val trackedFriend by host.session.trackedFriendLocation.collectAsStateWithLifecycle()
    val teleportState by host.session.teleportSession.collectAsStateWithLifecycle()
    val accountMaturity by host.session.accountMaturity.collectAsStateWithLifecycle()
    val activeContiguousRoute by host.activeContiguousRoute.collectAsStateWithLifecycle()
    val passportAccountScope = remember(host.prefs.gridKey, host.session.selfName) { host.activeAccountKey() }
    val passportRevision by host.explorationPassportStore.revision.collectAsStateWithLifecycle()
    val visitedRegionsList by produceState<List<VisitedRegionRecord>>(
        initialValue = emptyList(),
        key1 = passportAccountScope,
        key2 = passportRevision,
        key3 = suppressExplorationOverlays,
    ) {
        value = if (suppressExplorationOverlays) {
            emptyList()
        } else {
            withContext(Dispatchers.IO) {
                host.explorationPassportStore.loadVisitedRegions(passportAccountScope)
            }
        }
    }
    val visitedRegionsMap = remember(visitedRegionsList) {
        visitedRegionsList.associateBy { it.gridKey }
    }
    val explorationSummary = remember(visitedRegionsMap) {
        ExplorationContinents.summarize(visitedRegionsMap.mapValues { it.value.visitCount })
    }
    val hopItineraryState by host.hopItineraryController.state.collectAsStateWithLifecycle()
    val canSkipAndRetryLater = remember(teleportState, hopItineraryState) {
        host.hopItineraryController.canSkipAndRetryLater(teleportState)
    }
    val activeTeleportFailure = teleportState?.takeIf { it.phase == TeleportPhase.FAILED }
    val clipboard = LocalClipboard.current
    val density = LocalDensity.current
    val minTileSizePx = remember(density) { WorldMapViewport.minTileSizePxForDensity(density.density) }
    val defaultTileSizePx = maxOf(WorldMapViewport.DEFAULT_TILE_SIZE_PX, minTileSizePx)
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeMapSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_MAP] ?: "world"
    val isMiniMap = activeMapSubView == "mini"

    val uiState = remember(region.handle, host.prefs) {
        MapUiState(
            initialViewport = WorldMapViewport(
                centerGridX = region.gridX + 0.5f,
                centerGridY = region.gridY + 0.5f,
                tileSizePx = defaultTileSizePx,
            ),
            initialOverlayLayers = WorldMapOverlayLayers.fromPrefs(host.prefs),
        )
    }
    var worldZoomLevel by rememberSaveable { mutableIntStateOf(1) }
    var activeInspectorTab by rememberSaveable { mutableStateOf("sim_info") }
    var isInspectorExpanded by rememberSaveable { mutableStateOf(false) }
    var jumpGridXInput by rememberSaveable { mutableStateOf("") }
    var jumpGridYInput by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(minTileSizePx) {
        if (uiState.viewport.tileSizePx < minTileSizePx) {
            uiState.viewport = uiState.viewport.copy(tileSizePx = minTileSizePx)
        }
    }
    val landmarkUnresolvedMsg = stringResource(UiComponentsR.string.world_places_landmark_unresolved)
    val landmarkReadOnlyMsg = stringResource(FeatureWorldToolsR.string.world_places_landmark_readonly)

    val tileSpan = MapTiles.tileSpan(worldZoomLevel)
    val effectiveViewport = remember(uiState.viewport, tileSpan) {
        if (tileSpan == 1) uiState.viewport else uiState.viewport.copy(tileSizePx = uiState.viewport.tileSizePx / tileSpan.toFloat())
    }

    val applyWorldZoom: (Float) -> Unit = { factor ->
        if (factor.isFinite() && factor > 0f) {
            val effectiveMax = maxOf(WorldMapViewport.MAX_TILE_SIZE_PX, minTileSizePx)
            val proposed = uiState.viewport.tileSizePx * factor
            when {
                proposed < minTileSizePx && worldZoomLevel < 4 -> {
                    worldZoomLevel += 1
                    uiState.viewport = uiState.viewport.copy(
                        tileSizePx = (proposed * 2f).coerceIn(minTileSizePx, effectiveMax),
                    )
                }

                proposed > effectiveMax && worldZoomLevel > 1 -> {
                    worldZoomLevel -= 1
                    uiState.viewport = uiState.viewport.copy(
                        tileSizePx = (proposed / 2f).coerceIn(minTileSizePx, effectiveMax),
                    )
                }

                else -> {
                    uiState.viewport = uiState.viewport.zoomBy(factor, minTileSizePx = minTileSizePx)
                }
            }
        }
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val displayLandmarks = remember(
        resolvedLandmarks,
        favoriteLandmarks,
        allLandmarks,
        activeLocaleTags,
        defaultLocale,
    ) {
        WorldMapLandmarksLogic.buildDisplayList(
            resolved = resolvedLandmarks,
            favorites = favoriteLandmarks,
            allLandmarks = allLandmarks,
            inv = host.session.inventory.value,
            locale = defaultLocale,
        )
    }

    LaunchedEffect(Unit) {
        host.session.loadPlacesFolders()
    }
    LaunchedEffect(favoriteLandmarks, allLandmarks) {
        host.session.resolveLandmarksForMap()
    }

    val syncSelectedCoords: (Float, Float, Float) -> Unit = { x, y, z ->
        uiState.coordXInput = x.roundToInt().coerceIn(
            MapScreenAccessibility.MIN_OVERRIDE_XY.toInt(),
            MapScreenAccessibility.MAX_OVERRIDE_XY.toInt(),
        ).toString()
        uiState.coordYInput = y.roundToInt().coerceIn(
            MapScreenAccessibility.MIN_OVERRIDE_XY.toInt(),
            MapScreenAccessibility.MAX_OVERRIDE_XY.toInt(),
        ).toString()
        uiState.coordZInput = z.roundToInt().coerceIn(
            MapScreenAccessibility.MIN_OVERRIDE_Z.toInt(),
            MapScreenAccessibility.MAX_OVERRIDE_Z.toInt(),
        ).toString()
    }

    val selectSearchResult: (MapBlockInfo, SlurlDestination?) -> Unit = { block, preserveDestination ->
        onDestinationChange(
            applyMapSearchSelection(
                uiState = uiState,
                block = block,
                currentRegion = region,
                agentZ = host.session.agentPosition.value?.z,
                preserveDestination = preserveDestination,
                syncSelectedCoords = syncSelectedCoords,
            ),
        )
    }

    val triggerRegionSearch: (String, Boolean, SlurlDestination?) -> Unit = { rawQuery, autoSelectFirst, preserveDestination ->
        launchMapRegionSearch(
            host = host,
            context = context,
            uiState = uiState,
            scope = scope,
            disconnectedMsg = disconnectedMsg,
            rawQuery = rawQuery,
            autoSelectFirst = autoSelectFirst,
            preserveDestination = preserveDestination,
            onSelect = selectSearchResult,
        )
    }

    val visibleBounds = remember(effectiveViewport, uiState.canvasSize, tileSpan) {
        effectiveViewport.visibleGridBounds(
            widthPx = uiState.canvasSize.width.toFloat().coerceAtLeast(1f),
            heightPx = uiState.canvasSize.height.toFloat().coerceAtLeast(1f),
            paddingTiles = tileSpan,
        )
    }

    val updateOverlayLayers: ((WorldMapOverlayLayers) -> WorldMapOverlayLayers) -> Unit = { transform ->
        val next = transform(uiState.overlayLayers)
        uiState.overlayLayers = next
        WorldMapOverlayLayers.saveToPrefs(host.prefs, next)
    }
    val activeMapItemTypes = remember(uiState.overlayLayers) { uiState.overlayLayers.activeMapItemTypes() }

    MapScreenSearchAndViewportEffects(
        host = host,
        uiState = uiState,
        region = region,
        trackedFriend = trackedFriend,
        visibleBounds = visibleBounds,
        activeMapItemTypes = activeMapItemTypes,
        onDestinationChange = onDestinationChange,
        syncSelectedCoords = syncSelectedCoords,
        triggerRegionSearch = triggerRegionSearch,
    )

    val sharedTerrainBitmap = if (mapServerUrl == null) {
        host.terrainTileBitmap.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val sharedTerrainTile: ImageBitmap? = remember(sharedTerrainBitmap) {
        sharedTerrainBitmap?.asImageBitmap()
    }
    val localTerrainTile = remember(region.gridX, region.gridY, mapServerUrl, sharedTerrainTile) {
        if (mapServerUrl == null) {
            val cacheKey = localTerrainTileCacheKey(region.gridX, region.gridY)
            if (sharedTerrainTile != null) {
                tileBitmapCache.put(cacheKey, sharedTerrainTile)
                sharedTerrainTile
            } else {
                tileBitmapCache.get(cacheKey)
            }
        } else {
            null
        }
    }

    val latestMapBlocks by rememberUpdatedState(mapBlocks)
    val latestRegion by rememberUpdatedState(region)
    val routeGuidance = remember(activeContiguousRoute, region.gridX, region.gridY, suppressExplorationOverlays) {
        if (suppressExplorationOverlays) {
            null
        } else {
            WorldMapRoutePlanner.computeGuidance(activeContiguousRoute, region.gridX, region.gridY)
        }
    }
    val clearActiveRoute: () -> Unit = {
        uiState.activeRoutePlanJob?.cancel()
        uiState.isPlanningRoute = false
        host.clearActiveContiguousRoute()
    }
    val planContiguousRoute: (WorldMapSimInfoSnapshot) -> Unit = { target ->
        if (!suppressExplorationOverlays) {
            launchContiguousRoutePlan(
                host = host,
                context = context,
                uiState = uiState,
                currentRegion = latestRegion,
                maxMaturity = accountMaturity.current,
                isConnected = isConnected,
                target = target,
                scope = scope,
                snack = snack,
            )
        }
    }

    val worldMapDoubleTapTeleport by host.worldMapDoubleTapTeleport.collectAsStateWithLifecycle()
    val onSelectTile: (MapTapResult) -> Unit = remember(host, scope, snack) {
        { hit ->
            when (hit) {
                is MapTapResult.OnlineRegion -> {
                    uiState.selectedTarget = hit
                    val curRegion = latestRegion
                    val hitBlock = latestMapBlocks[hit.gridX to hit.gridY]
                    val landingZ = MapScreenAccessibility.resolveLandingAltitude(
                        isSameRegion = hit.gridX == curRegion.gridX && hit.gridY == curRegion.gridY,
                        agentZ = host.session.agentPosition.value?.z,
                        targetWaterHeight = hitBlock?.waterHeight,
                    )
                    syncSelectedCoords(hit.localX, hit.localY, landingZ)
                    onDestinationChange("${hit.regionName}/${hit.localX.toInt()}/${hit.localY.toInt()}/${landingZ.toInt()}")
                }

                is MapTapResult.OfflineWater -> {
                    uiState.selectedTarget = null
                    val _ = scope.launch {
                        snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_offline_water_unavailable, hit.gridX, hit.gridY))
                    }
                }
            }
        }
    }
    val onDoubleTapTile: (MapTapResult) -> Unit = remember(host, scope, snack, disconnectedMsg, onSelectTile) {
        { hit ->
            onSelectTile(hit)
            if (hit is MapTapResult.OnlineRegion) {
                val curRegion = latestRegion
                val hitBlock = latestMapBlocks[hit.gridX to hit.gridY]
                val landingZ = MapScreenAccessibility.resolveLandingAltitude(
                    isSameRegion = hit.gridX == curRegion.gridX && hit.gridY == curRegion.gridY,
                    agentZ = host.session.agentPosition.value?.z,
                    targetWaterHeight = hitBlock?.waterHeight,
                )
                val dest = SlurlDestination(
                    region = hit.regionName,
                    x = hit.localX.toInt(),
                    y = hit.localY.toInt(),
                    z = landingZ.toInt(),
                )
                val _ = scope.launch {
                    handleMapTeleportRequest(
                        session = host.session,
                        dest = dest,
                        disconnectedMessage = disconnectedMsg,
                        fallbackErrorMessage = context.getString(FeatureWorldToolsR.string.world_map_teleport_failed),
                        onDisconnected = { msg -> val _ = scope.launch { snack.showSnackbar(msg) } },
                        errorMapper = { err ->
                            err.toUserFacingError(
                                context = context,
                                fallbackResId = FeatureWorldToolsR.string.world_map_teleport_failed,
                            )
                        },
                    )
                }
            }
        }
    }

    val parsedLocalCoords = remember(destination) { SlurlParser.parseLocalCoordinates(destination) }
    val parsedDestination = remember(destination, parsedLocalCoords) {
        if (parsedLocalCoords != null) null else SlurlParser.parse(destination)
    }
    val applyLocalCoordinateJump: (LocalCoordinates) -> Unit = { coords ->
        val currentSel = uiState.selectedTarget
        val baseTarget = currentSel ?: MapTapResult.OnlineRegion(
            gridX = region.gridX,
            gridY = region.gridY,
            localX = coords.x.toFloat(),
            localY = coords.y.toFloat(),
            regionName = region.name?.takeIf { it.isNotBlank() }
                ?: mapBlocks[region.gridX to region.gridY]?.name?.takeIf { it.isNotBlank() }
                ?: context.getString(FeatureWorldToolsR.string.world_map_region_generic_fallback),
            regionHandle = region.handle,
            access = region.access,
        )
        val focusedTarget = baseTarget.copy(
            localX = coords.x.toFloat(),
            localY = coords.y.toFloat(),
        )
        uiState.viewport = uiState.viewport.copy(
            centerGridX = focusedTarget.gridX + focusedTarget.localX / 256f,
            centerGridY = focusedTarget.gridY + focusedTarget.localY / 256f,
        )
        uiState.selectedTarget = focusedTarget
        syncSelectedCoords(coords.x.toFloat(), coords.y.toFloat(), coords.z.toFloat())
        onDestinationChange("${focusedTarget.regionName}/${coords.x}/${coords.y}/${coords.z}")
        uiState.activeSearchJob?.cancel()
        uiState.isSearching = false
        uiState.searchResults = emptyList()
        uiState.lastSearchQuery = null
        uiState.searchError = null
        uiState.userTypedSearchQuery = null
    }
    val openBookmarkDialog: () -> Unit = {
        val defaultName = buildMapBookmarkDefaultName(
            context = context,
            region = region,
            agentPosition = host.session.agentPosition.value,
            parcelName = host.session.parcel.value?.name,
        )
        val tree = placesSnapshot.landmarkTree
        uiState.landmarkDialogs.openCreate(
            name = defaultName,
            description = "",
            pinToFavorites = true,
            targetFolderId = tree.rootFolderId ?: tree.destinationFolders.firstOrNull()?.folderId,
        )
    }
    val triggerTeleport: () -> Unit = {
        val _ = scope.launch {
            val localCoords = SlurlParser.parseLocalCoordinates(destination)
            val dest = if (localCoords != null) {
                val targetRegionName = uiState.selectedTarget?.regionName?.takeIf { it.isNotBlank() }
                    ?: region.name?.takeIf { it.isNotBlank() }
                targetRegionName?.let {
                    SlurlDestination(
                        region = it,
                        x = localCoords.x,
                        y = localCoords.y,
                        z = localCoords.z,
                    )
                }
            } else {
                SlurlParser.parse(destination)
            }
            if (dest == null) {
                snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_enter_valid_destination))
                return@launch
            }
            handleMapTeleportRequest(
                session = host.session,
                dest = dest,
                disconnectedMessage = disconnectedMsg,
                fallbackErrorMessage = context.getString(FeatureWorldToolsR.string.world_map_teleport_failed),
                onDisconnected = { msg -> val _ = scope.launch { snack.showSnackbar(msg) } },
                errorMapper = { err ->
                    err.toUserFacingError(
                        context = context,
                        fallbackResId = FeatureWorldToolsR.string.world_map_teleport_failed,
                    )
                },
            )
        }
    }

    return MapScreenState(
        uiState = uiState,
        isConnected = isConnected,
        disconnectedMsg = disconnectedMsg,
        teleportHistory = teleportHistory,
        mapServerUrl = mapServerUrl,
        mapBlocks = mapBlocks,
        mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
        mapBlocksLoading = mapBlocksLoading,
        mapItems = mapItems,
        placesSnapshot = placesSnapshot,
        activeBeacon = activeBeacon,
        trackedFriend = trackedFriend,
        accountMaturity = accountMaturity,
        activeContiguousRoute = activeContiguousRoute,
        visitedRegionsList = visitedRegionsList,
        visitedRegionsMap = visitedRegionsMap,
        explorationSummary = explorationSummary,
        canSkipAndRetryLater = canSkipAndRetryLater,
        activeTeleportFailure = activeTeleportFailure,
        clipboard = clipboard,
        minTileSizePx = minTileSizePx,
        defaultTileSizePx = defaultTileSizePx,
        isMiniMap = isMiniMap,
        worldZoomLevel = worldZoomLevel,
        onWorldZoomLevelChange = { worldZoomLevel = it },
        activeInspectorTab = activeInspectorTab,
        onActiveInspectorTabChange = { activeInspectorTab = it },
        isInspectorExpanded = isInspectorExpanded,
        onIsInspectorExpandedChange = { isInspectorExpanded = it },
        jumpGridXInput = jumpGridXInput,
        onJumpGridXInputChange = { jumpGridXInput = it },
        jumpGridYInput = jumpGridYInput,
        onJumpGridYInputChange = { jumpGridYInput = it },
        landmarkUnresolvedMsg = landmarkUnresolvedMsg,
        landmarkReadOnlyMsg = landmarkReadOnlyMsg,
        tileSpan = tileSpan,
        effectiveViewport = effectiveViewport,
        applyWorldZoom = applyWorldZoom,
        displayLandmarks = displayLandmarks,
        syncSelectedCoords = syncSelectedCoords,
        selectSearchResult = selectSearchResult,
        triggerRegionSearch = triggerRegionSearch,
        visibleBounds = visibleBounds,
        updateOverlayLayers = updateOverlayLayers,
        activeMapItemTypes = activeMapItemTypes,
        localTerrainTile = localTerrainTile,
        latestMapBlocks = latestMapBlocks,
        latestRegion = latestRegion,
        routeGuidance = routeGuidance,
        clearActiveRoute = clearActiveRoute,
        planContiguousRoute = planContiguousRoute,
        worldMapDoubleTapTeleport = worldMapDoubleTapTeleport,
        onSelectTile = onSelectTile,
        onDoubleTapTile = onDoubleTapTile,
        parsedLocalCoords = parsedLocalCoords,
        parsedDestination = parsedDestination,
        applyLocalCoordinateJump = applyLocalCoordinateJump,
        openBookmarkDialog = openBookmarkDialog,
        triggerTeleport = triggerTeleport,
    )
}

@Composable
private fun MapScreenSearchAndViewportEffects(
    host: ViewerHost,
    uiState: MapUiState,
    region: RegionInfo,
    trackedFriend: TrackedFriendLocation?,
    visibleBounds: GridBounds,
    activeMapItemTypes: List<Int>,
    onDestinationChange: (String) -> Unit,
    syncSelectedCoords: (Float, Float, Float) -> Unit,
    triggerRegionSearch: (String, Boolean, SlurlDestination?) -> Unit,
) {
    LaunchedEffect(uiState.userTypedSearchQuery) {
        val raw = uiState.userTypedSearchQuery?.trim().orEmpty()
        if (SlurlParser.parseLocalCoordinates(raw) != null) {
            uiState.activeSearchJob?.cancel()
            uiState.isSearching = false
            uiState.searchResults = emptyList()
            uiState.lastSearchQuery = null
            uiState.searchError = null
            return@LaunchedEffect
        }
        val regionToken = raw.substringBefore('/').trim()
        if (regionToken.length >= 2) {
            delay(350L)
            triggerRegionSearch(regionToken, false, null)
        } else if (raw.isEmpty() && uiState.userTypedSearchQuery != null) {
            uiState.activeSearchJob?.cancel()
            uiState.isSearching = false
            uiState.searchResults = emptyList()
            uiState.lastSearchQuery = null
            uiState.searchError = null
        }
    }

    val pendingMapDest by host.pendingMapDestination.collectAsStateWithLifecycle()
    LaunchedEffect(pendingMapDest) {
        val target = pendingMapDest ?: return@LaunchedEffect
        onDestinationChange(target.toCoordinatePath())
        syncSelectedCoords(target.x.toFloat(), target.y.toFloat(), target.z.toFloat())
        host.consumePendingMapDestination()
        if (target.region.isNotBlank()) {
            triggerRegionSearch(target.region, true, target)
        }
    }

    val pendingMapQuery by host.pendingMapRegionQuery.collectAsStateWithLifecycle()
    LaunchedEffect(pendingMapQuery) {
        val pending = host.consumePendingMapRegionQuery()
        if (!pending.isNullOrBlank()) {
            onDestinationChange(pending)
            triggerRegionSearch(pending, true, null)
        }
    }

    val trackedFriendId = trackedFriend?.friendId
    val trackedFriendStatus = trackedFriend?.status
    val trackedFriendUpdatedAtMs = trackedFriend?.updatedAtMs
    LaunchedEffect(trackedFriendId, trackedFriendStatus, trackedFriendUpdatedAtMs) {
        val loc = trackedFriend
        if (loc != null && loc.status == TrackedFriendLocation.Status.LOCATED) {
            uiState.viewport = MapScreenAccessibility.centerViewportOnTrackedFriend(uiState.viewport, loc)
        }
    }

    // Debounced, chunked grid-wide MapBlockRequest query (>= 200 ms) as the resident pans or zooms.
    LaunchedEffect(visibleBounds) {
        delay(WorldMapViewport.MAP_BLOCK_DEBOUNCE_MS)
        val _ = host.session.requestMapBlocksForViewport(
            minX = visibleBounds.minX,
            maxX = visibleBounds.maxX,
            minY = visibleBounds.minY,
            maxY = visibleBounds.maxY,
            centerX = uiState.viewport.centerGridX,
            centerY = uiState.viewport.centerGridY,
        )
    }

    // Load detailed sim info (agent dots, telehubs, infohubs, land sales, events) for selected/current region.
    val inspectedRegionHandle = uiState.selectedTarget?.regionHandle ?: region.handle
    LaunchedEffect(inspectedRegionHandle, activeMapItemTypes) {
        if (activeMapItemTypes.isNotEmpty()) {
            val _ = host.session.requestRegionMapItems(
                regionHandle = inspectedRegionHandle,
                itemTypes = activeMapItemTypes,
            )
        }
    }
}

private fun launchContiguousRoutePlan(
    host: ViewerHost,
    context: Context,
    uiState: MapUiState,
    currentRegion: RegionInfo,
    maxMaturity: MaturityRating?,
    isConnected: Boolean,
    target: WorldMapSimInfoSnapshot,
    scope: CoroutineScope,
    snack: SnackbarHostState,
) {
    uiState.activeRoutePlanJob?.cancel()
    val corridor = WorldMapRoutePlanner.computeCorridorBounds(
        startX = currentRegion.gridX,
        startY = currentRegion.gridY,
        goalX = target.gridX,
        goalY = target.gridY,
    )
    if (corridor == null) {
        host.clearActiveContiguousRoute()
        val _ = scope.launch {
            snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_route_unreachable_too_far))
        }
        return
    }
    uiState.activeRoutePlanJob = scope.launch {
        val currentJob = coroutineContext[Job]
        uiState.isPlanningRoute = true
        try {
            var result = WorldMapRoutePlanner.findRoute(
                startX = currentRegion.gridX,
                startY = currentRegion.gridY,
                startRegionName = currentRegion.name,
                startAccess = currentRegion.access,
                goalX = target.gridX,
                goalY = target.gridY,
                blocks = host.session.mapBlocks.value,
                maxMaturity = maxMaturity,
            )
            if (result is RoutePlanResult.Unreachable &&
                (result.reason == RouteUnreachableReason.NO_CONTIGUOUS_PATH || result.reason == RouteUnreachableReason.DESTINATION_OFFLINE) &&
                isConnected
            ) {
                val _ = host.session.requestMapBlocksForViewport(
                    minX = corridor.minX,
                    maxX = corridor.maxX,
                    minY = corridor.minY,
                    maxY = corridor.maxY,
                    centerX = (currentRegion.gridX + target.gridX) / 2f,
                    centerY = (currentRegion.gridY + target.gridY) / 2f,
                )
                repeat(10) {
                    delay(250L)
                    val retry = WorldMapRoutePlanner.findRoute(
                        startX = currentRegion.gridX,
                        startY = currentRegion.gridY,
                        startRegionName = currentRegion.name,
                        startAccess = currentRegion.access,
                        goalX = target.gridX,
                        goalY = target.gridY,
                        blocks = host.session.mapBlocks.value,
                        maxMaturity = maxMaturity,
                    )
                    result = retry
                    if (retry is RoutePlanResult.Found) return@repeat
                }
            }
            if (!isActive) return@launch
            when (val finalResult = result) {
                is RoutePlanResult.Found -> {
                    host.setActiveContiguousRoute(finalResult.route)
                    val crossingsLabel = context.resources.getQuantityString(
                        FeatureWorldToolsR.plurals.world_map_route_crossings_count,
                        finalResult.route.totalCrossings,
                        finalResult.route.totalCrossings,
                    )
                    snack.showSnackbar(
                        context.getString(
                            FeatureWorldToolsR.string.world_map_route_planned_notice,
                            target.regionName,
                            crossingsLabel,
                            finalResult.route.estimatedDistanceMeters,
                        ),
                    )
                }

                RoutePlanResult.AlreadyAtDestination -> {
                    host.clearActiveContiguousRoute()
                    snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_route_already_here))
                }

                is RoutePlanResult.Unreachable -> {
                    host.clearActiveContiguousRoute()
                    val reasonRes = when (finalResult.reason) {
                        RouteUnreachableReason.DESTINATION_OFFLINE -> FeatureWorldToolsR.string.world_map_route_unreachable_offline
                        RouteUnreachableReason.EXCEEDS_MATURITY -> FeatureWorldToolsR.string.world_map_route_unreachable_maturity
                        RouteUnreachableReason.NO_CONTIGUOUS_PATH -> FeatureWorldToolsR.string.world_map_route_unreachable_no_path
                        RouteUnreachableReason.TOO_FAR -> FeatureWorldToolsR.string.world_map_route_unreachable_too_far
                    }
                    snack.showSnackbar(context.getString(reasonRes))
                }
            }
        } finally {
            if (uiState.activeRoutePlanJob == currentJob) {
                uiState.isPlanningRoute = false
            }
        }
    }
}
