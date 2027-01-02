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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ExplorationContinents
import app.linkpoint.core.tools.LocalCoordinates
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RoutePlanResult
import app.linkpoint.core.tools.RouteUnreachableReason
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.tools.WorldMapRoutePlanner
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.data.VisitedRegionRecord
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal fun Modifier.mapGridSummarySemantics(description: String): Modifier = this.semantics(properties = MapScreenAccessibility.buildMapGridSemantics(description))

/** Visible region-grid bounds covered by the current [WorldMapViewport]. */
internal data class GridBounds(val minX: Int, val maxX: Int, val minY: Int, val maxY: Int)

/** Result of tapping a coordinate on [WorldMapCanvas]. */
internal sealed class MapTapResult {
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
internal data class WorldMapViewport(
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
        val coordsFallback = context?.getString(R.string.world_map_region_coords_fallback, gx, gy) ?: "Region $gx, $gy"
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
internal fun localTerrainTileCacheKey(gridX: Int, gridY: Int): String = "$gridX,$gridY"

/** Bounded LRU cache for procedural or decoded map tile bitmaps. */
internal class MapTileBitmapLruCache<V>(val maxEntries: Int = 64) {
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

internal class MapUiState(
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

internal data class ReactiveMapTierCacheState<V>(
    val deviceTier: DeviceTier,
    val tierDefaults: DeviceTierDefaults,
    val tileBitmapCache: MapTileBitmapLruCache<V>,
)

@Composable
internal fun <V> rememberReactiveMapTierCacheState(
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

internal data class VisibleTileOutcome(
    val state: MapTileLoadState,
    val isOnlineRegion: Boolean,
)

internal enum class WorldMapTileStatus {
    LIVE,
    CDN_UNREACHABLE,
    HIDDEN,
}

internal fun resolveWorldMapTileStatus(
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
internal fun MapScreen(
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
            title = stringResource(R.string.world_rlva_world_map_locked_title),
            message = stringResource(R.string.world_rlva_world_map_locked_message),
            onEmergencyClear = {
                host.session.rlva.clearAll()
                host.session.setRlvaEnabled(rlvaEnabled)
            },
            onDisableRlva = { host.setRlvaEnabled(false) },
        )
        return
    }
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val region by host.session.region.collectAsStateWithLifecycle()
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
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val clipboard = LocalClipboard.current
    var destination by rememberSaveable { mutableStateOf("") }
    val r = region
    if (r == null || r.handle == 0L) {
        LinkpointStateBlock(
            message = stringResource(R.string.world_map_waiting_region_data),
            kind = StateBlockKind.LOADING,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    if (hideLocation) {
        RlvaLockedScreenPlaceholder(
            title = stringResource(R.string.world_rlva_location_locked_title),
            message = stringResource(R.string.world_rlva_location_locked_message),
            onEmergencyClear = {
                host.session.rlva.clearAll()
                host.session.setRlvaEnabled(rlvaEnabled)
            },
            onDisableRlva = { host.setRlvaEnabled(false) },
        )
        return
    }

    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val density = LocalDensity.current
    val minTileSizePx = remember(density) { WorldMapViewport.minTileSizePxForDensity(density.density) }
    val defaultTileSizePx = maxOf(WorldMapViewport.DEFAULT_TILE_SIZE_PX, minTileSizePx)
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeMapSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_MAP] ?: "world"
    val isMiniMap = activeMapSubView == "mini"
    val mapTierCacheState = rememberReactiveMapTierCacheState<ImageBitmap>(
        activeGridCacheKeyFlow = host.activeGridCacheKey,
        deviceTierFlow = host.deviceTierState,
        trimSignalFlow = host.mapTileCacheTrimSignal,
    )
    val tierDefaults = mapTierCacheState.tierDefaults
    val tileBitmapCache = mapTierCacheState.tileBitmapCache

    val uiState = remember(r.handle, host.prefs) {
        MapUiState(
            initialViewport = WorldMapViewport(
                centerGridX = r.gridX + 0.5f,
                centerGridY = r.gridY + 0.5f,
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
    with(uiState) {
        LaunchedEffect(minTileSizePx) {
            if (viewport.tileSizePx < minTileSizePx) {
                viewport = viewport.copy(tileSizePx = minTileSizePx)
            }
        }
        val landmarkUnresolvedMsg = stringResource(R.string.world_places_landmark_unresolved)
        val landmarkReadOnlyMsg = stringResource(R.string.world_places_landmark_readonly)

        val tileSpan = MapTiles.tileSpan(worldZoomLevel)
        val effectiveViewport = remember(viewport, tileSpan) {
            if (tileSpan == 1) viewport else viewport.copy(tileSizePx = viewport.tileSizePx / tileSpan.toFloat())
        }

        val applyWorldZoom: (Float) -> Unit = { factor ->
            applyWorldMapZoomStep(
                uiState = uiState,
                factor = factor,
                minTileSizePx = minTileSizePx,
                worldZoomLevel = worldZoomLevel,
                onWorldZoomLevelChange = { worldZoomLevel = it },
            )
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

        val syncSelectedCoords: (Float, Float, Float) -> Unit = { x, y, z ->
            syncMapSelectedCoords(uiState, x, y, z)
        }

        fun selectSearchResult(
            block: MapBlockInfo,
            preserveDestination: SlurlDestination? = null,
        ) {
            destination = applyMapSearchSelection(
                uiState = uiState,
                block = block,
                currentRegion = r,
                agentZ = host.session.agentPosition.value?.z,
                preserveDestination = preserveDestination,
                syncSelectedCoords = syncSelectedCoords,
            )
        }

        fun triggerRegionSearch(
            rawQuery: String,
            autoSelectFirst: Boolean,
            preserveDestination: SlurlDestination? = null,
        ) {
            launchMapRegionSearch(
                host = host,
                context = context,
                uiState = uiState,
                scope = scope,
                disconnectedMsg = disconnectedMsg,
                rawQuery = rawQuery,
                autoSelectFirst = autoSelectFirst,
                preserveDestination = preserveDestination,
                onSelect = ::selectSearchResult,
            )
        }

        val visibleBounds = remember(effectiveViewport, canvasSize, tileSpan) {
            effectiveViewport.visibleGridBounds(
                widthPx = canvasSize.width.toFloat().coerceAtLeast(1f),
                heightPx = canvasSize.height.toFloat().coerceAtLeast(1f),
                paddingTiles = tileSpan,
            )
        }
        val updateOverlayLayers: ((WorldMapOverlayLayers) -> WorldMapOverlayLayers) -> Unit = { transform ->
            val next = transform(overlayLayers)
            overlayLayers = next
            WorldMapOverlayLayers.saveToPrefs(host.prefs, next)
        }
        val activeMapItemTypes = remember(overlayLayers) { overlayLayers.activeMapItemTypes() }

        MapScreenEffects(
            host = host,
            uiState = uiState,
            favoriteLandmarks = favoriteLandmarks,
            allLandmarks = allLandmarks,
            trackedFriend = trackedFriend,
            visibleBounds = visibleBounds,
            inspectedRegionHandle = selectedTarget?.regionHandle ?: r.handle,
            activeMapItemTypes = activeMapItemTypes,
            onDestinationChange = { destination = it },
            syncSelectedCoords = syncSelectedCoords,
            triggerRegionSearch = ::triggerRegionSearch,
        )
        val localTerrainTile = rememberMapLocalTerrainTile(
            host = host,
            gridX = r.gridX,
            gridY = r.gridY,
            mapServerUrl = mapServerUrl,
            getCachedTile = tileBitmapCache::get,
            putCachedTile = tileBitmapCache::put,
        )

        val latestMapBlocks by rememberUpdatedState(mapBlocks)
        val latestRegion by rememberUpdatedState(r)
        val routeGuidance = remember(activeContiguousRoute, r.gridX, r.gridY, suppressExplorationOverlays) {
            if (suppressExplorationOverlays) {
                null
            } else {
                WorldMapRoutePlanner.computeGuidance(activeContiguousRoute, r.gridX, r.gridY)
            }
        }
        val clearActiveRoute: () -> Unit = {
            activeRoutePlanJob?.cancel()
            isPlanningRoute = false
            host.clearActiveContiguousRoute()
        }
        val planContiguousRoute: (WorldMapSimInfoSnapshot) -> Unit = { target ->
            if (!suppressExplorationOverlays) {
                launchMapContiguousRoutePlan(
                    host = host,
                    context = context,
                    uiState = uiState,
                    scope = scope,
                    snack = snack,
                    currentRegion = latestRegion,
                    maxMaturity = accountMaturity.current,
                    isConnected = isConnected,
                    target = target,
                )
            }
        }
        val worldMapDoubleTapTeleport by host.worldMapDoubleTapTeleport.collectAsStateWithLifecycle()
        val (onSelectTile, onDoubleTapTile) = rememberMapTileTapHandlers(
            host = host,
            context = context,
            uiState = uiState,
            scope = scope,
            snack = snack,
            disconnectedMsg = disconnectedMsg,
            latestRegionProvider = { latestRegion },
            latestMapBlocksProvider = { latestMapBlocks },
            syncSelectedCoords = syncSelectedCoords,
            onDestinationChange = { destination = it },
        )

        val parsedLocalCoords = remember(destination) { SlurlParser.parseLocalCoordinates(destination) }
        val parsedDestination = remember(destination, parsedLocalCoords) {
            if (parsedLocalCoords != null) null else SlurlParser.parse(destination)
        }
        val applyLocalCoordinateJump: (LocalCoordinates) -> Unit = { coords ->
            destination = applyMapLocalCoordinateJump(
                context = context,
                uiState = uiState,
                currentRegion = r,
                mapBlocks = mapBlocks,
                coords = coords,
                syncSelectedCoords = syncSelectedCoords,
            )
        }
        val openBookmarkDialog: () -> Unit = {
            openMapBookmarkDialog(
                context = context,
                host = host,
                region = r,
                landmarkDialogs = landmarkDialogs,
                defaultTargetFolderId = placesSnapshot.landmarkTree.let { tree ->
                    tree.rootFolderId ?: tree.destinationFolders.firstOrNull()?.folderId
                },
            )
        }
        val triggerTeleport: () -> Unit = {
            launchMapDestinationTeleport(
                host = host,
                context = context,
                scope = scope,
                snack = snack,
                disconnectedMsg = disconnectedMsg,
                destination = destination,
                selectedTarget = selectedTarget,
                currentRegion = r,
            )
        }

        val worldMapCanvas: @Composable (Modifier, Boolean, Boolean, Float) -> Unit =
            { mod, compactPortrait, showFloatingSearch, reservedBottomDp ->
                WorldMapCanvasPanel(
                    host = host,
                    uiState = uiState,
                    modifier = mod,
                    r = r,
                    mapServerUrl = mapServerUrl,
                    mapBlocks = mapBlocks,
                    mapBlocksLoading = mapBlocksLoading,
                    mapItems = mapItems,
                    trackedFriend = trackedFriend,
                    defaultTileSizePx = defaultTileSizePx,
                    worldZoomLevel = worldZoomLevel,
                    onWorldZoomLevelChange = { worldZoomLevel = it },
                    onJumpGridXInputChange = { jumpGridXInput = it },
                    onJumpGridYInputChange = { jumpGridYInput = it },
                    tileSpan = tileSpan,
                    effectiveViewport = effectiveViewport,
                    applyWorldZoom = applyWorldZoom,
                    displayLandmarks = displayLandmarks,
                    visibleBounds = visibleBounds,
                    updateOverlayLayers = updateOverlayLayers,
                    localTerrainTile = localTerrainTile,
                    latestMapBlocks = latestMapBlocks,
                    latestRegion = latestRegion,
                    tierDefaults = tierDefaults,
                    onDestinationChange = { destination = it },
                    onSelectTile = onSelectTile,
                    doubleTapTeleportEnabled = worldMapDoubleTapTeleport,
                    onDoubleTapTile = onDoubleTapTile,
                    snack = snack,
                    isCompactPortrait = compactPortrait,
                    showFloatingSearch = showFloatingSearch,
                    isMiniMap = isMiniMap,
                    hideLocation = hideLocation,
                    reservedBottomDp = reservedBottomDp,
                    isConnected = isConnected,
                    destination = destination,
                    parsedDestination = parsedDestination,
                    parsedLocalCoordinates = parsedLocalCoords,
                    onJumpToCoordinates = applyLocalCoordinateJump,
                    onUserSearchInputChange = { updated ->
                        destination = updated
                        userTypedSearchQuery = updated
                        if (updated.isBlank()) {
                            activeSearchJob?.cancel()
                            isSearching = false
                            searchResults = emptyList()
                            lastSearchQuery = null
                            searchError = null
                        }
                    },
                    onTriggerRegionSearch = { query, autoSelect, preserve ->
                        triggerRegionSearch(query, autoSelect, preserve)
                    },
                    onSelectSearchResult = { block ->
                        selectSearchResult(block, null)
                        searchResults = emptyList()
                        lastSearchQuery = null
                        userTypedSearchQuery = null
                    },
                    visitedRegions = visitedRegionsMap,
                    recentVisitedTrail = visitedRegionsList,
                    explorationSummary = explorationSummary,
                    activeRoute = if (suppressExplorationOverlays) null else activeContiguousRoute,
                    routeGuidance = routeGuidance,
                    suppressExplorationOverlays = suppressExplorationOverlays,
                )
            }

        val activeInspectorSheet: @Composable (Modifier, Boolean, Dp) -> Unit =
            { mod, compactPortrait, expandedMaxHeight ->
                MapInspectorSheet(
                    host = host,
                    context = context,
                    uiState = uiState,
                    modifier = mod,
                    isConnected = isConnected,
                    disconnectedMsg = disconnectedMsg,
                    r = r,
                    teleportHistory = teleportHistory,
                    mapBlocks = mapBlocks,
                    mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
                    mapItems = mapItems,
                    activeBeacon = activeBeacon,
                    trackedFriend = trackedFriend,
                    scope = scope,
                    snack = snack,
                    clipboard = clipboard,
                    destination = destination,
                    onDestinationChange = { destination = it },
                    parsedDestination = parsedDestination,
                    parsedLocalCoordinates = parsedLocalCoords,
                    onJumpToCoordinates = applyLocalCoordinateJump,
                    triggerTeleport = triggerTeleport,
                    triggerRegionSearch = ::triggerRegionSearch,
                    selectSearchResult = ::selectSearchResult,
                    minTileSizePx = minTileSizePx,
                    onWorldZoomLevelChange = { worldZoomLevel = it },
                    activeInspectorTab = activeInspectorTab,
                    onActiveInspectorTabChange = { activeInspectorTab = it },
                    landmarkUnresolvedMsg = landmarkUnresolvedMsg,
                    landmarkReadOnlyMsg = landmarkReadOnlyMsg,
                    displayLandmarks = displayLandmarks,
                    syncSelectedCoords = syncSelectedCoords,
                    activeMapItemTypes = activeMapItemTypes,
                    onBookmarkNameInputChange = {
                        landmarkDialogs.createNameInput = it.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH)
                    },
                    onBookmarkPinToFavoritesChange = { landmarkDialogs.createPinToFavorites = it },
                    isCompactPortrait = compactPortrait,
                    isExpanded = if (compactPortrait) isInspectorExpanded else true,
                    onExpandedChange = { isInspectorExpanded = it },
                    expandedMaxHeight = expandedMaxHeight,
                    visitedRegions = visitedRegionsMap,
                    explorationSummary = explorationSummary,
                    activeRoute = if (suppressExplorationOverlays) null else activeContiguousRoute,
                    suppressExplorationOverlays = suppressExplorationOverlays,
                    onPlanRoute = planContiguousRoute,
                    onClearRoute = clearActiveRoute,
                    onOpenPassport = {
                        if (!suppressExplorationOverlays) {
                            showPassportSheet = true
                        }
                    },
                )
            }

        MapScreenLayoutHost(
            host = host,
            cs = cs,
            rlvaEnabled = rlvaEnabled,
            isMiniMap = isMiniMap,
            miniMapLocked = miniMapLocked,
            hideLocation = hideLocation,
            isConnected = isConnected,
            disconnectedMsg = disconnectedMsg,
            destination = destination,
            isInspectorExpanded = isInspectorExpanded,
            activeTeleportFailure = activeTeleportFailure,
            accountMaturity = accountMaturity,
            canSkipAndRetryLater = canSkipAndRetryLater,
            scope = scope,
            snack = snack,
            onOpenMaturitySettings = onOpenMaturitySettings,
            onTriggerTeleport = triggerTeleport,
            onOpenBookmarkDialog = openBookmarkDialog,
            worldMapCanvas = worldMapCanvas,
            activeInspectorSheet = activeInspectorSheet,
        )

        MapScreenDialogs(
            host = host,
            uiState = uiState,
            isConnected = isConnected,
            hasTrashFolder = placesSnapshot.hasTrashFolder,
            landmarkTree = placesSnapshot.landmarkTree,
            disconnectedMsg = disconnectedMsg,
            scope = scope,
            snack = snack,
            clipboard = clipboard,
            jumpGridXInput = jumpGridXInput,
            onJumpGridXInputChange = { jumpGridXInput = it },
            jumpGridYInput = jumpGridYInput,
            onJumpGridYInputChange = { jumpGridYInput = it },
        )
    }
}

@Composable
private fun MapScreenEffects(
    host: ViewerHost,
    uiState: MapUiState,
    favoriteLandmarks: List<app.linkpoint.core.model.InventoryItem>,
    allLandmarks: List<app.linkpoint.core.model.InventoryItem>,
    trackedFriend: TrackedFriendLocation?,
    visibleBounds: GridBounds,
    inspectedRegionHandle: Long,
    activeMapItemTypes: List<Int>,
    onDestinationChange: (String) -> Unit,
    syncSelectedCoords: (Float, Float, Float) -> Unit,
    triggerRegionSearch: (String, Boolean, SlurlDestination?) -> Unit,
) {
    with(uiState) {
        LaunchedEffect(Unit) {
            host.session.loadPlacesFolders()
        }
        LaunchedEffect(favoriteLandmarks, allLandmarks) {
            host.session.resolveLandmarksForMap()
        }
        LaunchedEffect(userTypedSearchQuery) {
            val raw = userTypedSearchQuery?.trim().orEmpty()
            if (SlurlParser.parseLocalCoordinates(raw) != null) {
                activeSearchJob?.cancel()
                isSearching = false
                searchResults = emptyList()
                lastSearchQuery = null
                searchError = null
                return@LaunchedEffect
            }
            val regionToken = raw.substringBefore('/').trim()
            if (regionToken.length >= 2) {
                delay(350L)
                triggerRegionSearch(regionToken, false, null)
            } else if (raw.isEmpty() && userTypedSearchQuery != null) {
                activeSearchJob?.cancel()
                isSearching = false
                searchResults = emptyList()
                lastSearchQuery = null
                searchError = null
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
                viewport = MapScreenAccessibility.centerViewportOnTrackedFriend(viewport, loc)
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
                centerX = viewport.centerGridX,
                centerY = viewport.centerGridY,
            )
        }

        // Load detailed sim info (agent dots, telehubs, infohubs, land sales, events) for selected/current region.
        LaunchedEffect(inspectedRegionHandle, activeMapItemTypes) {
            if (activeMapItemTypes.isNotEmpty()) {
                val _ = host.session.requestRegionMapItems(
                    regionHandle = inspectedRegionHandle,
                    itemTypes = activeMapItemTypes,
                )
            }
        }
    }
}

private fun launchMapContiguousRoutePlan(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    currentRegion: RegionInfo,
    maxMaturity: app.linkpoint.core.model.MaturityRating?,
    isConnected: Boolean,
    target: WorldMapSimInfoSnapshot,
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
        scope.launch {
            snack.showSnackbar(context.getString(R.string.world_map_route_unreachable_too_far))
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
                        R.plurals.world_map_route_crossings_count,
                        finalResult.route.totalCrossings,
                        finalResult.route.totalCrossings,
                    )
                    snack.showSnackbar(
                        context.getString(
                            R.string.world_map_route_planned_notice,
                            target.regionName,
                            crossingsLabel,
                            finalResult.route.estimatedDistanceMeters,
                        ),
                    )
                }

                RoutePlanResult.AlreadyAtDestination -> {
                    host.clearActiveContiguousRoute()
                    snack.showSnackbar(context.getString(R.string.world_map_route_already_here))
                }

                is RoutePlanResult.Unreachable -> {
                    host.clearActiveContiguousRoute()
                    val reasonRes = when (finalResult.reason) {
                        RouteUnreachableReason.DESTINATION_OFFLINE -> R.string.world_map_route_unreachable_offline
                        RouteUnreachableReason.EXCEEDS_MATURITY -> R.string.world_map_route_unreachable_maturity
                        RouteUnreachableReason.NO_CONTIGUOUS_PATH -> R.string.world_map_route_unreachable_no_path
                        RouteUnreachableReason.TOO_FAR -> R.string.world_map_route_unreachable_too_far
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

private fun handleMapSelectTile(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    currentRegion: RegionInfo,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    hit: MapTapResult,
    syncSelectedCoords: (Float, Float, Float) -> Unit,
    onDestinationChange: (String) -> Unit,
) {
    when (hit) {
        is MapTapResult.OnlineRegion -> {
            uiState.selectedTarget = hit
            val hitBlock = mapBlocks[hit.gridX to hit.gridY]
            val landingZ = MapScreenAccessibility.resolveLandingAltitude(
                isSameRegion = hit.gridX == currentRegion.gridX && hit.gridY == currentRegion.gridY,
                agentZ = host.session.agentPosition.value?.z,
                targetWaterHeight = hitBlock?.waterHeight,
            )
            syncSelectedCoords(hit.localX, hit.localY, landingZ)
            onDestinationChange("${hit.regionName}/${hit.localX.toInt()}/${hit.localY.toInt()}/${landingZ.toInt()}")
        }

        is MapTapResult.OfflineWater -> {
            uiState.selectedTarget = null
            scope.launch {
                snack.showSnackbar(context.getString(R.string.world_map_offline_water_unavailable, hit.gridX, hit.gridY))
            }
        }
    }
}

private fun launchMapDoubleTapTeleport(
    host: ViewerHost,
    context: android.content.Context,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    disconnectedMsg: String,
    currentRegion: RegionInfo,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    hit: MapTapResult.OnlineRegion,
) {
    val hitBlock = mapBlocks[hit.gridX to hit.gridY]
    val landingZ = MapScreenAccessibility.resolveLandingAltitude(
        isSameRegion = hit.gridX == currentRegion.gridX && hit.gridY == currentRegion.gridY,
        agentZ = host.session.agentPosition.value?.z,
        targetWaterHeight = hitBlock?.waterHeight,
    )
    val dest = SlurlDestination(
        region = hit.regionName,
        x = hit.localX.toInt(),
        y = hit.localY.toInt(),
        z = landingZ.toInt(),
    )
    scope.launch {
        handleMapTeleportRequest(
            session = host.session,
            dest = dest,
            disconnectedMessage = disconnectedMsg,
            fallbackErrorMessage = context.getString(R.string.world_map_teleport_failed),
            onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
            errorMapper = { err ->
                err.toUserFacingError(
                    context = context,
                    fallbackResId = R.string.world_map_teleport_failed,
                )
            },
        )
    }
}

private fun applyMapLocalCoordinateJump(
    context: android.content.Context,
    uiState: MapUiState,
    currentRegion: RegionInfo,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    coords: LocalCoordinates,
    syncSelectedCoords: (Float, Float, Float) -> Unit,
): String {
    val baseTarget = uiState.selectedTarget ?: MapTapResult.OnlineRegion(
        gridX = currentRegion.gridX,
        gridY = currentRegion.gridY,
        localX = coords.x.toFloat(),
        localY = coords.y.toFloat(),
        regionName = currentRegion.name?.takeIf { it.isNotBlank() }
            ?: mapBlocks[currentRegion.gridX to currentRegion.gridY]?.name?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.world_map_region_generic_fallback),
        regionHandle = currentRegion.handle,
        access = currentRegion.access,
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
    uiState.activeSearchJob?.cancel()
    uiState.isSearching = false
    uiState.searchResults = emptyList()
    uiState.lastSearchQuery = null
    uiState.searchError = null
    uiState.userTypedSearchQuery = null
    return "${focusedTarget.regionName}/${coords.x}/${coords.y}/${coords.z}"
}

private fun launchMapDestinationTeleport(
    host: ViewerHost,
    context: android.content.Context,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    disconnectedMsg: String,
    destination: String,
    selectedTarget: MapTapResult.OnlineRegion?,
    currentRegion: RegionInfo,
) {
    scope.launch {
        val localCoords = SlurlParser.parseLocalCoordinates(destination)
        val dest = if (localCoords != null) {
            val targetRegionName = selectedTarget?.regionName?.takeIf { it.isNotBlank() }
                ?: currentRegion.name?.takeIf { it.isNotBlank() }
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
            snack.showSnackbar(context.getString(R.string.world_map_enter_valid_destination))
            return@launch
        }
        handleMapTeleportRequest(
            session = host.session,
            dest = dest,
            disconnectedMessage = disconnectedMsg,
            fallbackErrorMessage = context.getString(R.string.world_map_teleport_failed),
            onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
            errorMapper = { err ->
                err.toUserFacingError(
                    context = context,
                    fallbackResId = R.string.world_map_teleport_failed,
                )
            },
        )
    }
}

@Composable
private fun MapScreenLayoutHost(
    host: ViewerHost,
    cs: ColorScheme,
    rlvaEnabled: Boolean,
    isMiniMap: Boolean,
    miniMapLocked: Boolean,
    hideLocation: Boolean,
    isConnected: Boolean,
    disconnectedMsg: String,
    destination: String,
    isInspectorExpanded: Boolean,
    activeTeleportFailure: TeleportSessionState?,
    accountMaturity: app.linkpoint.core.model.AccountMaturityState,
    canSkipAndRetryLater: Boolean,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    onOpenMaturitySettings: () -> Unit,
    onTriggerTeleport: () -> Unit,
    onOpenBookmarkDialog: () -> Unit,
    worldMapCanvas: @Composable (Modifier, Boolean, Boolean, Float) -> Unit,
    activeInspectorSheet: @Composable (Modifier, Boolean, Dp) -> Unit,
) {
    val renderTeleportRecoverySheet: @Composable (TeleportSessionState, Modifier) -> Unit =
        { failure, sheetModifier ->
            TeleportRecoverySheet(
                teleport = failure,
                accountMaturity = accountMaturity,
                hideLocation = hideLocation,
                canSkipAndRetryLater = canSkipAndRetryLater,
                isConnected = isConnected,
                onRetry = { host.session.retryTeleport() },
                onTeleportHome = {
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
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
                    title = stringResource(R.string.world_rlva_minimap_locked_title),
                    message = stringResource(R.string.world_rlva_minimap_locked_message),
                    onEmergencyClear = {
                        host.session.rlva.clearAll()
                        host.session.setRlvaEnabled(rlvaEnabled)
                    },
                    onDisableRlva = { host.setRlvaEnabled(false) },
                )
            } else if (useTwoPaneMap) {
                Row(
                    Modifier
                        .fillMaxSize()
                        .padding(PaddingValues(LocalLinkpointDensity.current.cardPadding).withShellOverlayBottom())
                        .testTag(mapViewTag),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                ) {
                    movableCanvas(Modifier.weight(1.15f).fillMaxHeight())
                    Column(
                        modifier = Modifier
                            .weight(0.85f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        if (activeTeleportFailure != null) {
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
                            onTeleport = onTriggerTeleport,
                            onBookmark = onOpenBookmarkDialog,
                        )
                    }
                }
            }
        }
    }
}

internal fun buildMapBookmarkDefaultName(
    context: android.content.Context,
    region: RegionInfo,
    agentPosition: Vec3?,
    parcelName: String?,
): String {
    val px = (agentPosition?.x ?: 128f).toInt()
    val py = (agentPosition?.y ?: 128f).toInt()
    val pz = (agentPosition?.z ?: 30f).toInt()
    val simName = region.name?.takeIf { it.isNotBlank() }
        ?: context.getString(R.string.world_map_region_generic_fallback)
    val cleanParcel = parcelName?.takeIf { it.isNotBlank() }
    return if (cleanParcel != null) {
        "$cleanParcel, $simName ($px, $py, $pz)"
    } else {
        "$simName ($px, $py, $pz)"
    }
}

internal fun applyMapSearchSelection(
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

internal fun launchMapRegionSearch(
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
            uiState.searchError = e.toUserFacingError(context, fallbackResId = R.string.world_map_region_search_failed)
            uiState.searchResults = emptyList()
        } finally {
            if (uiState.activeSearchJob == currentJob) {
                uiState.isSearching = false
            }
        }
    }
}

internal suspend fun handleMapTeleportRequest(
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
internal fun MapPortraitActionFooter(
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
                    label = stringResource(R.string.world_map_landmarks_teleport),
                    icon = LinkpointIcons.World.TeleportZap,
                    enabled = canTeleport,
                    variant = ThemedButtonVariant.PRIMARY,
                    onClick = onTeleport,
                    testTag = "map_teleport_button",
                ),
                AdaptiveCardButtonAction(
                    label = stringResource(R.string.world_map_bookmark),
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
internal fun snapshotAgentZ(host: ViewerHost): Float? = host.session.agentPosition.value?.z

internal fun dispatchPhotoMemoryTeleport(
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

private fun applyWorldMapZoomStep(
    uiState: MapUiState,
    factor: Float,
    minTileSizePx: Float,
    worldZoomLevel: Int,
    onWorldZoomLevelChange: (Int) -> Unit,
) {
    if (!factor.isFinite() || factor <= 0f) return
    val effectiveMax = maxOf(WorldMapViewport.MAX_TILE_SIZE_PX, minTileSizePx)
    val proposed = uiState.viewport.tileSizePx * factor
    when {
        proposed < minTileSizePx && worldZoomLevel < 4 -> {
            onWorldZoomLevelChange(worldZoomLevel + 1)
            uiState.viewport = uiState.viewport.copy(
                tileSizePx = (proposed * 2f).coerceIn(minTileSizePx, effectiveMax),
            )
        }

        proposed > effectiveMax && worldZoomLevel > 1 -> {
            onWorldZoomLevelChange(worldZoomLevel - 1)
            uiState.viewport = uiState.viewport.copy(
                tileSizePx = (proposed / 2f).coerceIn(minTileSizePx, effectiveMax),
            )
        }

        else -> {
            uiState.viewport = uiState.viewport.zoomBy(factor, minTileSizePx = minTileSizePx)
        }
    }
}

private fun syncMapSelectedCoords(
    uiState: MapUiState,
    x: Float,
    y: Float,
    z: Float,
) {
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

@Composable
private fun rememberMapTileTapHandlers(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    disconnectedMsg: String,
    latestRegionProvider: () -> RegionInfo,
    latestMapBlocksProvider: () -> Map<Pair<Int, Int>, MapBlockInfo>,
    syncSelectedCoords: (Float, Float, Float) -> Unit,
    onDestinationChange: (String) -> Unit,
): Pair<(MapTapResult) -> Unit, (MapTapResult) -> Unit> {
    val onSelectTile: (MapTapResult) -> Unit = remember(host, scope, snack) {
        { hit ->
            handleMapSelectTile(
                host = host,
                context = context,
                uiState = uiState,
                scope = scope,
                snack = snack,
                currentRegion = latestRegionProvider(),
                mapBlocks = latestMapBlocksProvider(),
                hit = hit,
                syncSelectedCoords = syncSelectedCoords,
                onDestinationChange = onDestinationChange,
            )
        }
    }
    val onDoubleTapTile: (MapTapResult) -> Unit = remember(host, scope, snack, disconnectedMsg, onSelectTile) {
        { hit ->
            onSelectTile(hit)
            if (hit is MapTapResult.OnlineRegion) {
                launchMapDoubleTapTeleport(
                    host = host,
                    context = context,
                    scope = scope,
                    snack = snack,
                    disconnectedMsg = disconnectedMsg,
                    currentRegion = latestRegionProvider(),
                    mapBlocks = latestMapBlocksProvider(),
                    hit = hit,
                )
            }
        }
    }
    return onSelectTile to onDoubleTapTile
}

private fun openMapBookmarkDialog(
    context: android.content.Context,
    host: ViewerHost,
    region: RegionInfo,
    landmarkDialogs: LandmarkDialogsState,
    defaultTargetFolderId: java.util.UUID?,
) {
    val defaultName = buildMapBookmarkDefaultName(
        context = context,
        region = region,
        agentPosition = host.session.agentPosition.value,
        parcelName = host.session.parcel.value?.name,
    )
    landmarkDialogs.openCreate(
        name = defaultName,
        description = "",
        pinToFavorites = true,
        targetFolderId = defaultTargetFolderId,
    )
}

@Composable
private fun rememberMapLocalTerrainTile(
    host: ViewerHost,
    gridX: Int,
    gridY: Int,
    mapServerUrl: String?,
    getCachedTile: (String) -> ImageBitmap?,
    putCachedTile: (String, ImageBitmap) -> Unit,
): ImageBitmap? {
    val sharedTerrainBitmap = if (mapServerUrl == null) {
        host.terrainTileBitmap.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val sharedTerrainTile: ImageBitmap? = remember(sharedTerrainBitmap) {
        sharedTerrainBitmap?.asImageBitmap()
    }
    return remember(gridX, gridY, mapServerUrl, sharedTerrainTile) {
        if (mapServerUrl == null) {
            val cacheKey = localTerrainTileCacheKey(gridX, gridY)
            if (sharedTerrainTile != null) {
                putCachedTile(cacheKey, sharedTerrainTile)
                sharedTerrainTile
            } else {
                getCachedTile(cacheKey)
            }
        } else {
            null
        }
    }
}
