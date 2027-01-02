package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.MovableTwoPaneLayout
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

fun Modifier.mapGridSummarySemantics(description: String): Modifier = this.semantics(properties = MapScreenAccessibility.buildMapGridSemantics(description))

@Composable
private fun MapTwoPaneContent(
    availW: Dp,
    availH: Dp,
    mapViewTag: String,
    hasTeleportFailure: Boolean,
    movableCanvas: @Composable (Modifier) -> Unit,
    movableTeleportRecovery: @Composable (Modifier) -> Unit,
    movableInspector: @Composable (Modifier) -> Unit,
) {
    val cardPadding = LocalLinkpointDensity.current.cardPadding
    val sectionSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing
    val rowInnerWidth = (availW - cardPadding * 2).coerceAtLeast(0.dp)
    val inspectorPaneWidth = computeAdaptiveSidePaneWidth(
        containerWidth = rowInnerWidth,
        fraction = MAP_INSPECTOR_PANE_WIDTH_FRACTION,
        minWidth = MAP_INSPECTOR_PANE_MIN_WIDTH,
        maxWidth = ADAPTIVE_SPLIT_MAX_PANE_WIDTH,
        minPrimaryWidth = MAP_CANVAS_MIN_PRIMARY_WIDTH,
        dividerWidth = sectionSpacing,
    )
    Row(
        Modifier
            .fillMaxSize()
            .padding(PaddingValues(cardPadding).withShellOverlayBottom())
            .testTag(mapViewTag),
        horizontalArrangement = Arrangement.spacedBy(sectionSpacing),
    ) {
        movableCanvas(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .testTag("map_primary_pane"),
        )
        Column(
            modifier = Modifier
                .width(inspectorPaneWidth)
                .fillMaxHeight()
                .testTag("map_inspector_pane"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (hasTeleportFailure) {
                val twoPaneRecoveryMaxHeight = (availH * 0.45f).coerceAtLeast(160.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = twoPaneRecoveryMaxHeight),
                ) {
                    movableTeleportRecovery(Modifier.fillMaxWidth())
                }
            }
            movableInspector(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
        }
    }
}

/** Visible region-grid bounds covered by the current [WorldMapViewport]. */
data class GridBounds(val minX: Int, val maxX: Int, val minY: Int, val maxY: Int)

/** Result of tapping a coordinate on [WorldMapCanvas]. */
sealed class MapTapResult {
    data class OnlineRegion(
        val gridX: Int,
        val gridY: Int,
        val localX: Float,
        val localY: Float,
        val regionName: String,
        val access: Int?,
        val regionHandle: Long,
    ) : MapTapResult()

    data class OfflineWater(val gridX: Int, val gridY: Int) : MapTapResult()
}

/**
 * Pure coordinate & pan/zoom viewport model for [WorldMapCanvas].
 * Grid X increases East (right); Grid Y increases North (up).
 */
data class WorldMapViewport(
    val centerGridX: Float,
    val centerGridY: Float,
    val tileSizePx: Float = DEFAULT_TILE_SIZE_PX,
) {
    fun screenToGrid(tapX: Float, tapY: Float, widthPx: Float, heightPx: Float): Pair<Float, Float> {
        val safeTile = tileSizePx.coerceAtLeast(1f)
        val worldX = centerGridX + (tapX - widthPx / 2f) / safeTile
        val worldY = centerGridY - (tapY - heightPx / 2f) / safeTile
        return worldX to worldY
    }

    fun gridToScreen(worldX: Float, worldY: Float, widthPx: Float, heightPx: Float): Offset {
        val sx = widthPx / 2f + (worldX - centerGridX) * tileSizePx
        val sy = heightPx / 2f - (worldY - centerGridY) * tileSizePx
        return Offset(sx, sy)
    }

    fun panByPixels(panX: Float, panY: Float): WorldMapViewport {
        val safeTile = tileSizePx.coerceAtLeast(1f)
        return copy(
            centerGridX = (centerGridX - panX / safeTile).coerceIn(0f, 65535f),
            centerGridY = (centerGridY + panY / safeTile).coerceIn(0f, 65535f),
        )
    }

    fun panByRegions(dx: Float, dy: Float): WorldMapViewport = copy(
        centerGridX = (centerGridX + dx).coerceIn(0f, 65535f),
        centerGridY = (centerGridY + dy).coerceIn(0f, 65535f),
    )

    fun zoomBy(
        factor: Float,
        minTileSizePx: Float = MIN_TILE_SIZE_PX,
    ): WorldMapViewport {
        val effectiveMin = minTileSizePx.coerceAtLeast(MIN_TILE_SIZE_PX)
        val effectiveMax = maxOf(MAX_TILE_SIZE_PX, effectiveMin)
        return copy(
            tileSizePx = (tileSizePx * factor).coerceIn(effectiveMin, effectiveMax),
        )
    }

    fun visibleGridBounds(widthPx: Float, heightPx: Float, paddingTiles: Int = 1): GridBounds {
        val safeTile = tileSizePx.coerceAtLeast(1f)
        val halfW = (widthPx / 2f) / safeTile
        val halfH = (heightPx / 2f) / safeTile
        val minX = (floor(centerGridX - halfW).toInt() - paddingTiles).coerceAtLeast(0)
        val maxX = (ceil(centerGridX + halfW).toInt() + paddingTiles).coerceIn(minX, 65535)
        val minY = (floor(centerGridY - halfH).toInt() - paddingTiles).coerceAtLeast(0)
        val maxY = (ceil(centerGridY + halfH).toInt() + paddingTiles).coerceIn(minY, 65535)
        return GridBounds(minX, maxX, minY, maxY)
    }

    /**
     * Intersects [visibleBounds] with a center-anchored square of half-span [maxHalfSpan] around
     * `(floor(centerGridX), floor(centerGridY))` so zooming out on large screens never clips
     * right/top tiles asymmetrically or drops the center region.
     */
    fun renderGridBounds(visibleBounds: GridBounds, maxHalfSpan: Int = MAX_RENDER_HALF_SPAN): GridBounds {
        val centerX = floor(centerGridX).toInt()
        val centerY = floor(centerGridY).toInt()
        val startX = maxOf(visibleBounds.minX, (centerX - maxHalfSpan).coerceAtLeast(0))
        val endX = minOf(visibleBounds.maxX, (centerX + maxHalfSpan).coerceAtMost(65535))
        val startY = maxOf(visibleBounds.minY, (centerY - maxHalfSpan).coerceAtLeast(0))
        val endY = minOf(visibleBounds.maxY, (centerY + maxHalfSpan).coerceAtMost(65535))
        return GridBounds(startX, maxOf(startX, endX), startY, maxOf(startY, endY))
    }

    fun resolveTap(
        tapX: Float,
        tapY: Float,
        widthPx: Float,
        heightPx: Float,
        blocks: Map<Pair<Int, Int>, MapBlockInfo>,
        currentGridX: Int,
        currentGridY: Int,
        currentRegionName: String?,
        currentAccess: Int?,
        context: android.content.Context? = null,
    ): MapTapResult {
        val (worldX, worldY) = screenToGrid(tapX, tapY, widthPx, heightPx)
        val gx = floor(worldX).toInt()
        val gy = floor(worldY).toInt()
        if (gx < 0 || gy < 0) return MapTapResult.OfflineWater(gx, gy)
        val isCurrent = gx == currentGridX && gy == currentGridY
        val block = blocks[gx to gy]
        val isOnline = isCurrent || MapTiles.isBlockOnline(block)
        if (!isOnline) {
            return MapTapResult.OfflineWater(gx, gy)
        }
        val localX = ((worldX - gx) * 256f).coerceIn(1f, 254f)
        val localY = ((worldY - gy) * 256f).coerceIn(1f, 254f)
        val coordsFallback = context?.getString(FeatureWorldToolsR.string.world_map_region_coords_fallback, gx, gy) ?: "Region $gx, $gy"
        val name = block?.name?.takeIf { it.isNotBlank() }
            ?: if (isCurrent) {
                currentRegionName?.takeIf { it.isNotBlank() } ?: coordsFallback
            } else {
                coordsFallback
            }
        val access = block?.access ?: if (isCurrent) currentAccess else null
        return MapTapResult.OnlineRegion(
            gridX = gx,
            gridY = gy,
            localX = localX,
            localY = localY,
            regionName = name,
            access = access,
            regionHandle = MapTiles.regionHandle(gx, gy),
        )
    }

    companion object {
        const val MIN_TILE_SIZE_PX = 48f
        const val MIN_TILE_SIZE_DP = 24f
        const val MAX_TILE_SIZE_PX = 280f
        const val DEFAULT_TILE_SIZE_PX = 112f
        const val MAP_BLOCK_DEBOUNCE_MS = 200L
        const val MAX_RENDER_HALF_SPAN = 12

        /** Enforce density-aware minimum tile size (`>= 24.dp` and `>= MIN_TILE_SIZE_PX`). */
        fun minTileSizePxForDensity(density: Float): Float = maxOf(MIN_TILE_SIZE_PX, MIN_TILE_SIZE_DP * density.coerceAtLeast(1f))
    }
}

/** Stable per-region cache key for procedural terrain tiles in [MapTileBitmapLruCache]. */
fun localTerrainTileCacheKey(gridX: Int, gridY: Int): String = "$gridX,$gridY"

/** Bounded LRU cache for procedural or decoded map tile bitmaps. */
class MapTileBitmapLruCache<V>(val maxEntries: Int = 64) {
    private val map = object : LinkedHashMap<String, V>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(key: String): V? = map[key]

    @Synchronized
    fun put(key: String, value: V) {
        map[key] = value
    }

    @Synchronized
    fun size(): Int = map.size

    @Synchronized
    fun clear() = map.clear()
}

class MapUiState(
    initialViewport: WorldMapViewport,
    initialOverlayLayers: WorldMapOverlayLayers,
) {
    var viewport by mutableStateOf(initialViewport)
    var canvasSize by mutableStateOf(IntSize(400, 400))
    var selectedTarget by mutableStateOf<MapTapResult.OnlineRegion?>(null)
    var mapDestinationBeacon by mutableStateOf<MapTapResult.OnlineRegion?>(null)
    var showJumpGridDialog by mutableStateOf(false)
    var coordXInput by mutableStateOf("")
    var coordYInput by mutableStateOf("")
    var coordZInput by mutableStateOf("")
    var searchResults by mutableStateOf<List<MapBlockInfo>>(emptyList())
    var isSearching by mutableStateOf(false)
    var lastSearchQuery by mutableStateOf<String?>(null)
    var searchError by mutableStateOf<String?>(null)
    var activeSearchJob by mutableStateOf<Job?>(null)
    val landmarkDialogs: LandmarkDialogsState = LandmarkDialogsState()
    var overlayLayers by mutableStateOf(initialOverlayLayers)
    var showLegendSheet by mutableStateOf(false)
    var showMapControlsSheet by mutableStateOf(false)
    var showPassportSheet by mutableStateOf(false)
    var isPlanningRoute by mutableStateOf(false)
    var activeRoutePlanJob by mutableStateOf<Job?>(null)
    var showPanPad by mutableStateOf(false)
    var userTypedSearchQuery by mutableStateOf<String?>(null)
}

data class ReactiveMapTierCacheState<V>(
    val deviceTier: DeviceTier,
    val tierDefaults: DeviceTierDefaults,
    val tileBitmapCache: MapTileBitmapLruCache<V>,
)

@Composable
fun <V> rememberReactiveMapTierCacheState(
    activeGridCacheKeyFlow: StateFlow<String>,
    deviceTierFlow: StateFlow<DeviceTier>,
    trimSignalFlow: StateFlow<Long>,
): ReactiveMapTierCacheState<V> {
    val activeGridCacheKey by activeGridCacheKeyFlow.collectAsStateWithLifecycle()
    val deviceTier by deviceTierFlow.collectAsStateWithLifecycle()
    val tierDefaults = remember(deviceTier) { DeviceTierDefaults.forTier(deviceTier) }
    val tileBitmapCache = remember(activeGridCacheKey, tierDefaults.worldMapTileBitmapCacheEntries) {
        MapTileBitmapLruCache<V>(maxEntries = tierDefaults.worldMapTileBitmapCacheEntries)
    }
    LaunchedEffect(trimSignalFlow, tileBitmapCache) {
        trimSignalFlow.drop(1).collect {
            tileBitmapCache.clear()
        }
    }
    return ReactiveMapTierCacheState(
        deviceTier = deviceTier,
        tierDefaults = tierDefaults,
        tileBitmapCache = tileBitmapCache,
    )
}

data class VisibleTileOutcome(
    val state: MapTileLoadState,
    val isOnlineRegion: Boolean,
)

enum class WorldMapTileStatus {
    LIVE,
    CDN_UNREACHABLE,
    HIDDEN,
}

fun resolveWorldMapTileStatus(
    outcomes: Collection<VisibleTileOutcome>,
): WorldMapTileStatus {
    var hasLoaded = false
    for (outcome in outcomes) {
        if (outcome.isOnlineRegion && outcome.state == MapTileLoadState.UNAVAILABLE) {
            return WorldMapTileStatus.CDN_UNREACHABLE
        }
        if (outcome.state == MapTileLoadState.LOADED) {
            hasLoaded = true
        }
    }
    return if (hasLoaded) WorldMapTileStatus.LIVE else WorldMapTileStatus.HIDDEN
}

@Composable
fun MapScreen(host: ViewerHost) {
    MapScreen(host = host, onOpenMaturitySettings = {})
}

@Composable
fun MapScreen(
    host: ViewerHost,
    onOpenMaturitySettings: () -> Unit,
) {
    val context = LocalContext.current
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val worldMapLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canOpenWorldMap()
    }
    val hideLocation = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
    val miniMapLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowMinimap()
    }
    val suppressExplorationOverlays = shouldSuppressExplorationOverlays(
        worldMapLocked = worldMapLocked,
        hideLocation = hideLocation,
        miniMapLocked = miniMapLocked,
    )
    if (worldMapLocked) {
        RlvaLockedScreenPlaceholder(
            title = stringResource(FeatureWorldToolsR.string.world_rlva_world_map_locked_title),
            message = stringResource(FeatureWorldToolsR.string.world_rlva_world_map_locked_message),
            onEmergencyClear = {
                host.session.rlva.clearAll()
                host.session.setRlvaEnabled(rlvaEnabled)
            },
            onDisableRlva = { host.setRlvaEnabled(false) },
        )
        return
    }
    val region by host.session.region.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var destination by rememberSaveable { mutableStateOf("") }
    val r = region
    if (r == null || r.handle == 0L) {
        WorldMapWaitingRegionState()
        return
    }
    if (hideLocation) {
        RlvaLockedScreenPlaceholder(
            title = stringResource(FeatureWorldToolsR.string.world_rlva_location_locked_title),
            message = stringResource(FeatureWorldToolsR.string.world_rlva_location_locked_message),
            onEmergencyClear = {
                host.session.rlva.clearAll()
                host.session.setRlvaEnabled(rlvaEnabled)
            },
            onDisableRlva = { host.setRlvaEnabled(false) },
        )
        return
    }

    val mapTierCacheState = rememberReactiveMapTierCacheState<ImageBitmap>(
        activeGridCacheKeyFlow = host.activeGridCacheKey,
        deviceTierFlow = host.deviceTierState,
        trimSignalFlow = host.mapTileCacheTrimSignal,
    )
    val tierDefaults = mapTierCacheState.tierDefaults
    val tileBitmapCache = mapTierCacheState.tileBitmapCache
    val state = rememberMapScreenState(
        host = host,
        context = context,
        region = r,
        suppressExplorationOverlays = suppressExplorationOverlays,
        tileBitmapCache = tileBitmapCache,
        destination = destination,
        onDestinationChange = { destination = it },
        scope = scope,
        snack = snack,
    )

    val worldMapCanvas: @Composable (Modifier, Boolean, Boolean, Float) -> Unit =
        { mod, compactPortrait, showFloatingSearch, reservedBottomDp ->
            WorldMapCanvasPanel(
                host = host,
                uiState = state.uiState,
                modifier = mod,
                r = r,
                mapServerUrl = state.mapServerUrl,
                mapBlocks = state.mapBlocks,
                mapBlocksLoading = state.mapBlocksLoading,
                mapItems = state.mapItems,
                trackedFriend = state.trackedFriend,
                defaultTileSizePx = state.defaultTileSizePx,
                worldZoomLevel = state.worldZoomLevel,
                onWorldZoomLevelChange = state.onWorldZoomLevelChange,
                onJumpGridXInputChange = state.onJumpGridXInputChange,
                onJumpGridYInputChange = state.onJumpGridYInputChange,
                tileSpan = state.tileSpan,
                effectiveViewport = state.effectiveViewport,
                applyWorldZoom = state.applyWorldZoom,
                displayLandmarks = state.displayLandmarks,
                visibleBounds = state.visibleBounds,
                updateOverlayLayers = state.updateOverlayLayers,
                localTerrainTile = state.localTerrainTile,
                latestMapBlocks = state.latestMapBlocks,
                latestRegion = state.latestRegion,
                tierDefaults = tierDefaults,
                onDestinationChange = { destination = it },
                onSelectTile = state.onSelectTile,
                doubleTapTeleportEnabled = state.worldMapDoubleTapTeleport,
                onDoubleTapTile = state.onDoubleTapTile,
                snack = snack,
                isCompactPortrait = compactPortrait,
                showFloatingSearch = showFloatingSearch,
                isMiniMap = state.isMiniMap,
                hideLocation = hideLocation,
                reservedBottomDp = reservedBottomDp,
                isConnected = state.isConnected,
                destination = destination,
                parsedDestination = state.parsedDestination,
                parsedLocalCoordinates = state.parsedLocalCoords,
                onJumpToCoordinates = state.applyLocalCoordinateJump,
                onUserSearchInputChange = { updated ->
                    destination = updated
                    state.uiState.userTypedSearchQuery = updated
                    if (updated.isBlank()) {
                        state.uiState.activeSearchJob?.cancel()
                        state.uiState.isSearching = false
                        state.uiState.searchResults = emptyList()
                        state.uiState.lastSearchQuery = null
                        state.uiState.searchError = null
                    }
                },
                onTriggerRegionSearch = { query, autoSelect, preserve ->
                    state.triggerRegionSearch(query, autoSelect, preserve)
                },
                onSelectSearchResult = { block ->
                    state.selectSearchResult(block, null)
                    state.uiState.searchResults = emptyList()
                    state.uiState.lastSearchQuery = null
                    state.uiState.userTypedSearchQuery = null
                },
                visitedRegions = state.visitedRegionsMap,
                recentVisitedTrail = state.visitedRegionsList,
                explorationSummary = state.explorationSummary,
                activeRoute = if (suppressExplorationOverlays) null else state.activeContiguousRoute,
                routeGuidance = state.routeGuidance,
                suppressExplorationOverlays = suppressExplorationOverlays,
            )
        }

    val activeInspectorSheet: @Composable (Modifier, Boolean, Dp) -> Unit =
        { mod, compactPortrait, expandedMaxHeight ->
            MapInspectorSheet(
                host = host,
                context = context,
                uiState = state.uiState,
                modifier = mod,
                isConnected = state.isConnected,
                disconnectedMsg = state.disconnectedMsg,
                r = r,
                teleportHistory = state.teleportHistory,
                mapBlocks = state.mapBlocks,
                mapBlocksFetchedAtMs = state.mapBlocksFetchedAtMs,
                mapItems = state.mapItems,
                activeBeacon = state.activeBeacon,
                trackedFriend = state.trackedFriend,
                scope = scope,
                snack = snack,
                clipboard = state.clipboard,
                destination = destination,
                onDestinationChange = { destination = it },
                parsedDestination = state.parsedDestination,
                parsedLocalCoordinates = state.parsedLocalCoords,
                onJumpToCoordinates = state.applyLocalCoordinateJump,
                triggerTeleport = state.triggerTeleport,
                triggerRegionSearch = state.triggerRegionSearch,
                selectSearchResult = state.selectSearchResult,
                minTileSizePx = state.minTileSizePx,
                onWorldZoomLevelChange = state.onWorldZoomLevelChange,
                activeInspectorTab = state.activeInspectorTab,
                onActiveInspectorTabChange = state.onActiveInspectorTabChange,
                landmarkUnresolvedMsg = state.landmarkUnresolvedMsg,
                landmarkReadOnlyMsg = state.landmarkReadOnlyMsg,
                displayLandmarks = state.displayLandmarks,
                syncSelectedCoords = state.syncSelectedCoords,
                activeMapItemTypes = state.activeMapItemTypes,
                onBookmarkNameInputChange = {
                    state.uiState.landmarkDialogs.createNameInput = it.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH)
                },
                onBookmarkPinToFavoritesChange = { state.uiState.landmarkDialogs.createPinToFavorites = it },
                isCompactPortrait = compactPortrait,
                isExpanded = if (compactPortrait) state.isInspectorExpanded else true,
                onExpandedChange = state.onIsInspectorExpandedChange,
                expandedMaxHeight = expandedMaxHeight,
                visitedRegions = state.visitedRegionsMap,
                explorationSummary = state.explorationSummary,
                activeRoute = if (suppressExplorationOverlays) null else state.activeContiguousRoute,
                suppressExplorationOverlays = suppressExplorationOverlays,
                onPlanRoute = state.planContiguousRoute,
                onClearRoute = state.clearActiveRoute,
                onOpenPassport = {
                    if (!suppressExplorationOverlays) {
                        state.uiState.showPassportSheet = true
                    }
                },
            )
        }

    val renderTeleportRecoverySheet: @Composable (TeleportSessionState, Modifier) -> Unit =
        { failure, sheetModifier ->
            TeleportRecoverySheet(
                teleport = failure,
                accountMaturity = state.accountMaturity,
                hideLocation = hideLocation,
                canSkipAndRetryLater = state.canSkipAndRetryLater,
                isConnected = state.isConnected,
                onRetry = { host.session.retryTeleport() },
                onTeleportHome = {
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = state.disconnectedMsg,
                        onDisconnected = { msg -> val _ = scope.launch { snack.showSnackbar(msg) } },
                    ) {
                        host.session.teleportHome()
                    }
                },
                onDismiss = { host.session.cancelTeleportSession() },
                onCancelAutoRetry = { host.session.cancelTeleportAutoRetry() },
                onRaiseMaturityAndRetry = { host.raiseAccountMaturityAndRetryTeleport() },
                onOpenMaturitySettings = {
                    host.session.cancelTeleportSession()
                    host.openSettingsTargetKey.value = SETTINGS_MATURITY_PANEL_KEY
                    host.openSettingsRequested.value = true
                    onOpenMaturitySettings()
                },
                onSkipAndRetryLater = {
                    val _ = host.hopItineraryController.skipAndRetryLaterCurrentStop()
                },
                modifier = sheetModifier,
            )
        }

    MapScreenContentHost(
        host = host,
        rlvaEnabled = rlvaEnabled,
        miniMapLocked = miniMapLocked,
        isMiniMap = state.isMiniMap,
        isConnected = state.isConnected,
        destination = destination,
        isInspectorExpanded = state.isInspectorExpanded,
        activeTeleportFailure = state.activeTeleportFailure,
        snack = snack,
        triggerTeleport = state.triggerTeleport,
        openBookmarkDialog = state.openBookmarkDialog,
        worldMapCanvas = worldMapCanvas,
        activeInspectorSheet = activeInspectorSheet,
        renderTeleportRecoverySheet = renderTeleportRecoverySheet,
    )

    MapScreenDialogs(
        host = host,
        uiState = state.uiState,
        isConnected = state.isConnected,
        hasTrashFolder = state.placesSnapshot.hasTrashFolder,
        landmarkTree = state.placesSnapshot.landmarkTree,
        disconnectedMsg = state.disconnectedMsg,
        scope = scope,
        snack = snack,
        clipboard = state.clipboard,
        jumpGridXInput = state.jumpGridXInput,
        onJumpGridXInputChange = state.onJumpGridXInputChange,
        jumpGridYInput = state.jumpGridYInput,
        onJumpGridYInputChange = state.onJumpGridYInputChange,
    )
}

@Composable
private fun MapScreenContentHost(
    host: ViewerHost,
    rlvaEnabled: Boolean,
    miniMapLocked: Boolean,
    isMiniMap: Boolean,
    isConnected: Boolean,
    destination: String,
    isInspectorExpanded: Boolean,
    activeTeleportFailure: TeleportSessionState?,
    snack: SnackbarHostState,
    triggerTeleport: () -> Unit,
    openBookmarkDialog: () -> Unit,
    worldMapCanvas: @Composable (Modifier, Boolean, Boolean, Float) -> Unit,
    activeInspectorSheet: @Composable (Modifier, Boolean, Dp) -> Unit,
    renderTeleportRecoverySheet: @Composable (TeleportSessionState, Modifier) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val windowLayoutClass = LocalWindowLayoutClass.current
    val splitSelection = LocalNonWorldSplitSelection.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availW = maxWidth
        val availH = maxHeight
        val useTwoPaneMap = windowLayoutClass.canUseInternalTwoPaneSplitInPane(availW, splitSelection)
        val showPortraitBottomChrome = MapScreenAccessibility.shouldShowPortraitBottomChrome(availH.value)
        val compactShellBottomPadding = if (!showPortraitBottomChrome) {
            LocalShellOverlayInsets.current.calculateBottomPadding()
        } else {
            0.dp
        }
        val reservedBottomDp = if (showPortraitBottomChrome) 68f else 0f
        val inspectorAvailH = if (!showPortraitBottomChrome && activeTeleportFailure == null) {
            (availH - compactShellBottomPadding).coerceAtLeast(0.dp)
        } else {
            availH
        }
        val baseExpandedMaxHeight = MapScreenAccessibility.computeExpandedInspectorMaxHeightDp(inspectorAvailH.value).dp
        val expandedMaxHeight = if (!showPortraitBottomChrome && activeTeleportFailure == null && compactShellBottomPadding > 0.dp) {
            val compactScrollBudget = (availH - compactShellBottomPadding - 200.dp).coerceAtLeast(48.dp)
            minOf(baseExpandedMaxHeight, compactScrollBudget)
        } else {
            baseExpandedMaxHeight
        }
        val currentRecoveryContent = rememberUpdatedState<(@Composable (Modifier) -> Unit)> { recoveryMod ->
            activeTeleportFailure?.let { failure ->
                renderTeleportRecoverySheet(failure, recoveryMod)
            }
        }
        val movableTeleportRecovery = remember {
            movableContentOf<Modifier> { recoveryMod ->
                currentRecoveryContent.value(recoveryMod)
            }
        }
        val canvasCompactPortrait = !useTwoPaneMap
        val canvasShowFloatingSearch = !useTwoPaneMap
        val canvasReservedBottomDp = if (!isMiniMap && canvasShowFloatingSearch) reservedBottomDp else 0f
        val inspectorCompactPortrait = !useTwoPaneMap
        val inspectorExpandedMaxHeight = if (useTwoPaneMap) Dp.Unspecified else expandedMaxHeight
        val mapViewTag = if (isMiniMap) "map_mini_view" else "map_world_view"
        MovableTwoPaneLayout(
            primaryContent = { canvasMod ->
                worldMapCanvas(
                    canvasMod,
                    canvasCompactPortrait,
                    canvasShowFloatingSearch,
                    canvasReservedBottomDp,
                )
            },
            secondaryContent = { inspectorMod ->
                activeInspectorSheet(
                    inspectorMod,
                    inspectorCompactPortrait,
                    inspectorExpandedMaxHeight,
                )
            },
            layoutKey = useTwoPaneMap to (isMiniMap && miniMapLocked),
        ) { movableCanvas, movableInspector ->
            if (isMiniMap && miniMapLocked) {
                RlvaLockedScreenPlaceholder(
                    title = stringResource(FeatureWorldToolsR.string.world_rlva_minimap_locked_title),
                    message = stringResource(FeatureWorldToolsR.string.world_rlva_minimap_locked_message),
                    onEmergencyClear = {
                        host.session.rlva.clearAll()
                        host.session.setRlvaEnabled(rlvaEnabled)
                    },
                    onDisableRlva = { host.setRlvaEnabled(false) },
                )
            } else if (useTwoPaneMap) {
                MapTwoPaneContent(
                    availW = availW,
                    availH = availH,
                    mapViewTag = mapViewTag,
                    hasTeleportFailure = activeTeleportFailure != null,
                    movableCanvas = movableCanvas,
                    movableTeleportRecovery = movableTeleportRecovery,
                    movableInspector = movableInspector,
                )
            } else {
                val portraitRecoveryMaxHeight = if (availH < 360.dp) {
                    (availH - compactShellBottomPadding - 180.dp).coerceAtLeast(96.dp)
                } else {
                    (availH * 0.42f).coerceIn(140.dp, 320.dp)
                }
                val padUpperOverlaysForShellDock = !showPortraitBottomChrome && activeTeleportFailure == null
                Column(
                    Modifier
                        .fillMaxSize()
                        .imePadding()
                        .testTag(mapViewTag),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        movableCanvas(Modifier.fillMaxSize())
                        if (!isMiniMap && (showPortraitBottomChrome || isInspectorExpanded)) {
                            movableInspector(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .then(
                                        if (padUpperOverlaysForShellDock) {
                                            Modifier.shellOverlayBottomPadding()
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                        }
                        LinkpointSnackbarHost(
                            hostState = snack,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .then(
                                    if (padUpperOverlaysForShellDock) {
                                        Modifier.shellOverlayBottomPadding()
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(
                                    horizontal = LocalLinkpointDensity.current.screenPadding,
                                    vertical = if (!isMiniMap && showPortraitBottomChrome) {
                                        LocalLinkpointDensity.current.minTouchTarget +
                                            LocalLinkpointDensity.current.sectionSpacing +
                                            LocalLinkpointDensity.current.menuItemVerticalPadding
                                    } else {
                                        LocalLinkpointDensity.current.menuItemVerticalPadding
                                    },
                                ),
                        )
                    }
                    if (activeTeleportFailure != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(cs.background)
                                .then(
                                    if (!showPortraitBottomChrome) {
                                        Modifier.shellOverlayBottomPadding()
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(
                                    start = LocalLinkpointDensity.current.screenPadding,
                                    end = LocalLinkpointDensity.current.screenPadding,
                                    top = LocalLinkpointDensity.current.listSpacing,
                                    bottom = LocalLinkpointDensity.current.listSpacing,
                                )
                                .heightIn(max = portraitRecoveryMaxHeight),
                        ) {
                            movableTeleportRecovery(Modifier.fillMaxWidth())
                        }
                    }
                    if (showPortraitBottomChrome) {
                        MapPortraitActionFooter(
                            isConnected = isConnected,
                            canTeleport = isConnected && destination.isNotBlank(),
                            onTeleport = triggerTeleport,
                            onBookmark = openBookmarkDialog,
                        )
                    }
                }
            }
        }
    }
}

fun buildMapBookmarkDefaultName(
    context: android.content.Context,
    region: RegionInfo,
    agentPosition: Vec3?,
    parcelName: String?,
): String {
    val px = (agentPosition?.x ?: 128f).toInt()
    val py = (agentPosition?.y ?: 128f).toInt()
    val pz = (agentPosition?.z ?: 30f).toInt()
    val simName = region.name?.takeIf { it.isNotBlank() }
        ?: context.getString(FeatureWorldToolsR.string.world_map_region_generic_fallback)
    val cleanParcel = parcelName?.takeIf { it.isNotBlank() }
    return if (cleanParcel != null) {
        "$cleanParcel, $simName ($px, $py, $pz)"
    } else {
        "$simName ($px, $py, $pz)"
    }
}

fun applyMapSearchSelection(
    uiState: MapUiState,
    block: MapBlockInfo,
    currentRegion: RegionInfo,
    agentZ: Float?,
    preserveDestination: SlurlDestination?,
    syncSelectedCoords: (Float, Float, Float) -> Unit,
): String {
    val baseTarget = MapScreenAccessibility.searchResultToTarget(block)
    uiState.viewport = MapScreenAccessibility.centerViewportOnBlock(uiState.viewport, block)
    return if (preserveDestination != null) {
        val targetX = preserveDestination.x.toFloat().coerceIn(
            MapScreenAccessibility.MIN_OVERRIDE_XY,
            MapScreenAccessibility.MAX_OVERRIDE_XY,
        )
        val targetY = preserveDestination.y.toFloat().coerceIn(
            MapScreenAccessibility.MIN_OVERRIDE_XY,
            MapScreenAccessibility.MAX_OVERRIDE_XY,
        )
        val targetZ = preserveDestination.z.toFloat().coerceIn(
            MapScreenAccessibility.MIN_OVERRIDE_Z,
            MapScreenAccessibility.MAX_OVERRIDE_Z,
        )
        uiState.selectedTarget = baseTarget.copy(localX = targetX, localY = targetY)
        syncSelectedCoords(targetX, targetY, targetZ)
        preserveDestination.toCoordinatePath()
    } else {
        uiState.selectedTarget = baseTarget
        val landingZ = MapScreenAccessibility.resolveLandingAltitude(
            isSameRegion = block.x == currentRegion.gridX && block.y == currentRegion.gridY,
            agentZ = agentZ,
            targetWaterHeight = block.waterHeight,
        )
        syncSelectedCoords(baseTarget.localX, baseTarget.localY, landingZ)
        "${block.name}/${baseTarget.localX.toInt()}/${baseTarget.localY.toInt()}/${landingZ.toInt()}"
    }
}

fun launchMapRegionSearch(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    scope: CoroutineScope,
    disconnectedMsg: String,
    rawQuery: String,
    autoSelectFirst: Boolean,
    preserveDestination: SlurlDestination?,
    onSelect: (MapBlockInfo, SlurlDestination?) -> Unit,
) {
    val query = rawQuery.trim()
    if (query.isEmpty() || SlurlParser.parseLocalCoordinates(query) != null) {
        uiState.activeSearchJob?.cancel()
        uiState.isSearching = false
        uiState.searchResults = emptyList()
        uiState.lastSearchQuery = null
        uiState.searchError = null
        return
    }
    uiState.activeSearchJob?.cancel()
    uiState.activeSearchJob = scope.launch {
        val currentJob = coroutineContext[Job]
        uiState.isSearching = true
        uiState.searchError = null
        uiState.lastSearchQuery = query
        try {
            var found: List<MapBlockInfo> = emptyList()
            val dispatched = runConnectedSessionAction(
                session = host.session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = { uiState.searchError = it },
            ) {
                found = host.session.searchRegionsByName(query, timeoutMs = 8_000L)
            }
            if (!isActive) return@launch
            if (dispatched) {
                uiState.searchResults = found
                if (autoSelectFirst && found.isNotEmpty()) {
                    val chosen = preserveDestination?.let { dest ->
                        found.firstOrNull { it.name.equals(dest.region, ignoreCase = true) }
                    } ?: found.first()
                    onSelect(chosen, preserveDestination)
                }
            } else {
                uiState.searchResults = emptyList()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isActive) return@launch
            uiState.searchError = e.toUserFacingError(context, fallbackResId = FeatureWorldToolsR.string.world_map_region_search_failed)
            uiState.searchResults = emptyList()
        } finally {
            if (uiState.activeSearchJob == currentJob) {
                uiState.isSearching = false
            }
        }
    }
}

suspend fun handleMapTeleportRequest(
    session: app.linkpoint.core.ViewerSession,
    dest: SlurlDestination,
    disconnectedMessage: String,
    fallbackErrorMessage: String,
    onDisconnected: (String) -> Unit,
    errorMapper: (Throwable) -> String = { fallbackErrorMessage },
    performTeleport: suspend (SlurlDestination) -> Unit = { target ->
        session.teleport(
            target.region,
            target.x.toFloat(),
            target.y.toFloat(),
            target.z.toFloat(),
        )
    },
) {
    try {
        val _ = runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onDisconnected,
        ) {
            performTeleport(dest)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (session.teleportSession.value == null) {
            val reason = errorMapper(e).takeIf { it.isNotBlank() } ?: fallbackErrorMessage
            val attempt = session.startTeleportSession(
                dest.region,
                TeleportPresentationMode.BANNER_REMOTE,
            ).attemptId
            session.failTeleportSession(
                reason = reason,
                attemptId = attempt,
            )
        }
    }
}

@Composable
fun MapPortraitActionFooter(
    isConnected: Boolean,
    canTeleport: Boolean,
    onTeleport: () -> Unit,
    onBookmark: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        modifier = modifier
            .fillMaxWidth()
            .testTag("map_portrait_footer"),
        shape = RectangleShape,
        containerColor = cs.surfaceContainer,
    ) {
        AdaptiveCardActionBar(
            actions = listOf(
                AdaptiveCardButtonAction(
                    label = stringResource(FeatureWorldToolsR.string.world_map_landmarks_teleport),
                    icon = LinkpointIcons.World.TeleportZap,
                    enabled = canTeleport,
                    variant = ThemedButtonVariant.PRIMARY,
                    onClick = onTeleport,
                    testTag = "map_teleport_button",
                ),
                AdaptiveCardButtonAction(
                    label = stringResource(FeatureWorldToolsR.string.world_map_bookmark),
                    icon = LinkpointIcons.World.BookmarkAdd,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.TONAL,
                    onClick = onBookmark,
                    testTag = "map_create_landmark_button",
                ),
            ),
            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
            horizontalSpacing = densityTokens.listSpacing,
            verticalSpacing = densityTokens.listSpacing,
            modifier = Modifier
                .fillMaxWidth()
                .shellOverlayBottomPadding()
                .safeBottomBarPadding()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
        )
    }
}
fun snapshotAgentZ(host: ViewerHost): Float? = host.session.agentPosition.value?.z

fun dispatchPhotoMemoryTeleport(
    session: ViewerSession,
    pin: WorldMapPhotoMemoryPin,
    entry: SnapshotJournalEntry,
    disconnectedMessage: String,
    rejectedMessage: String,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    onTeleportStarted: () -> Unit,
) {
    val tx = (entry.x ?: pin.representativeX).toFloat()
    val ty = (entry.y ?: pin.representativeY).toFloat()
    val tz = (entry.z ?: pin.representativeZ).toFloat()
    val label = "${pin.regionName} (${tx.toInt()}, ${ty.toInt()}, ${tz.toInt()})"
    var teleportStarted = false
    val dispatched = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = { msg ->
            scope.launch {
                snack.currentSnackbarData?.dismiss()
                snack.showSnackbar(msg)
            }
        },
    ) {
        teleportStarted = session.teleportByRegionHandle(
            regionHandle = pin.regionHandle,
            x = tx,
            y = ty,
            z = tz,
            destinationLabel = label,
        )
    }
    if (dispatched) {
        if (teleportStarted) {
            onTeleportStarted()
        } else {
            scope.launch {
                snack.currentSnackbarData?.dismiss()
                snack.showSnackbar(rejectedMessage)
            }
        }
    }
}

@Composable
private fun WorldMapWaitingRegionState() {
    LinkpointStateBlock(
        message = stringResource(FeatureWorldToolsR.string.world_map_waiting_region_data),
        kind = StateBlockKind.LOADING,
        applyShellOverlayBottomPadding = true,
        modifier = Modifier.fillMaxSize(),
    )
}
