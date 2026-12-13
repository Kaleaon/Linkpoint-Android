package app.linkpoint.viewer.ui

import android.content.ClipData
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal object MapScreenAccessibility {
    const val CENTER_BADGE_LABEL = "YOU"

    fun formatMapGridDescription(regionName: String?, gridX: Int, gridY: Int): String {
        val label = regionName?.trim()?.takeIf { it.isNotEmpty() } ?: "$gridX, $gridY"
        return "5 by 5 region map centered on current region $label"
    }

    fun buildMapGridSemantics(description: String): SemanticsPropertyReceiver.() -> Unit = {
        paneTitle = description
    }

    /** Compute integer zoom percentage relative to [WorldMapViewport.DEFAULT_TILE_SIZE_PX]. */
    fun formatWorldMapZoomPercent(tileSizePx: Float): Int = ((tileSizePx / WorldMapViewport.DEFAULT_TILE_SIZE_PX) * 100f).roundToInt().coerceAtLeast(1)

    /** Build non-pointer semantics and custom actions for the interactive world map canvas. */
    fun buildWorldMapCanvasSemantics(
        canvasDescription: String,
        canvasState: String,
        panNorthLabel: String,
        panSouthLabel: String,
        panEastLabel: String,
        panWestLabel: String,
        zoomInLabel: String,
        zoomOutLabel: String,
        recenterLabel: String,
        onPanNorth: () -> Unit,
        onPanSouth: () -> Unit,
        onPanEast: () -> Unit,
        onPanWest: () -> Unit,
        onZoomIn: () -> Unit,
        onZoomOut: () -> Unit,
        onRecenter: () -> Unit,
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = canvasDescription
        stateDescription = canvasState
        customActions = listOf(
            CustomAccessibilityAction(panNorthLabel) {
                onPanNorth()
                true
            },
            CustomAccessibilityAction(panSouthLabel) {
                onPanSouth()
                true
            },
            CustomAccessibilityAction(panEastLabel) {
                onPanEast()
                true
            },
            CustomAccessibilityAction(panWestLabel) {
                onPanWest()
                true
            },
            CustomAccessibilityAction(zoomInLabel) {
                onZoomIn()
                true
            },
            CustomAccessibilityAction(zoomOutLabel) {
                onZoomOut()
                true
            },
            CustomAccessibilityAction(recenterLabel) {
                onRecenter()
                true
            },
        )
    }

    fun formatTileContentDescription(
        regionName: String?,
        gridX: Int,
        gridY: Int,
        isCurrent: Boolean,
        isOnline: Boolean,
    ): String {
        if (!isOnline) {
            return "Offline water tile at $gridX, $gridY"
        }
        val cleanName = regionName?.trim()?.takeIf { it.isNotEmpty() }
        val base = if (cleanName != null) {
            "$cleanName, grid $gridX, $gridY"
        } else {
            "Region at grid $gridX, $gridY"
        }
        return if (isCurrent) "$base, current region" else base
    }

    /** Convert a tap offset inside a map tile to clamped local region coordinates (1..254). */
    fun tileTapToLocalCoords(
        tapX: Float,
        tapY: Float,
        tileWidth: Float,
        tileHeight: Float,
    ): Pair<Float, Float> {
        val w = tileWidth.coerceAtLeast(1f)
        val h = tileHeight.coerceAtLeast(1f)
        val localX = (tapX / w * 256f).coerceIn(1f, 254f)
        val localY = ((1f - tapY / h) * 256f).coerceIn(1f, 254f)
        return localX to localY
    }

    /** Build a 64-bit Second Life / OpenSim region handle from grid coordinates ([gridX], [gridY]). */
    fun regionHandleForGrid(gridX: Int, gridY: Int): Long = MapTiles.regionHandle(gridX, gridY)

    /** Convert a live region search result [MapBlockInfo] to a selectable [MapTapResult.OnlineRegion]. */
    fun searchResultToTarget(block: MapBlockInfo): MapTapResult.OnlineRegion = MapTapResult.OnlineRegion(
        gridX = block.x,
        gridY = block.y,
        localX = 128f,
        localY = 128f,
        regionName = block.name,
        access = block.access,
        regionHandle = MapTiles.regionHandle(block.x, block.y),
    )

    /** Center [viewport] on [block] while preserving the resident's current zoom level. */
    fun centerViewportOnBlock(viewport: WorldMapViewport, block: MapBlockInfo): WorldMapViewport = viewport.copy(
        centerGridX = (block.x + 0.5f).coerceIn(0f, 65535f),
        centerGridY = (block.y + 0.5f).coerceIn(0f, 65535f),
    )

    /**
     * Center [viewport] on a located friend beacon while preserving current zoom.
     * Leaves [viewport] unchanged when [tracked] is searching or unavailable (e.g. `(0.0, 0.0)`),
     * preventing the map from jumping to grid origin `(0, 0)`.
     */
    fun centerViewportOnTrackedFriend(
        viewport: WorldMapViewport,
        tracked: TrackedFriendLocation?,
    ): WorldMapViewport {
        if (tracked == null || tracked.status != TrackedFriendLocation.Status.LOCATED) {
            return viewport
        }
        return viewport.copy(
            centerGridX = (tracked.gridX + tracked.localX / 256f).coerceIn(0f, 65535f),
            centerGridY = (tracked.gridY + tracked.localY / 256f).coerceIn(0f, 65535f),
        )
    }

    /** Format resident count label for search results (e.g. "1 resident", "18 residents"). */
    fun formatResidentCount(agents: Int): String {
        val safe = agents.coerceAtLeast(0)
        return if (safe == 1) "1 resident" else "$safe residents"
    }
}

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

    fun zoomBy(factor: Float): WorldMapViewport = copy(
        tileSizePx = (tileSizePx * factor).coerceIn(MIN_TILE_SIZE_PX, MAX_TILE_SIZE_PX),
    )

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
        val name = block?.name?.takeIf { it.isNotBlank() }
            ?: if (isCurrent) {
                currentRegionName?.takeIf { it.isNotBlank() } ?: "Region $gx, $gy"
            } else {
                "Region $gx, $gy"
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
        const val MAX_TILE_SIZE_PX = 280f
        const val DEFAULT_TILE_SIZE_PX = 112f
        const val MAP_BLOCK_DEBOUNCE_MS = 200L
        const val MAX_RENDER_HALF_SPAN = 12
    }
}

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

@Composable
fun MapScreen(host: ViewerHost) {
    val rlvaEnabled by host.rlvaEnabled.collectAsState()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsState()
    val worldMapLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canOpenWorldMap()
    }
    val hideLocation = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
    if (worldMapLocked) {
        RlvaLockedScreenPlaceholder(
            title = "World Map",
            message = "World Map access is currently restricted by an active RLVa command (@showworldmap).",
            onEmergencyClear = {
                host.session.rlva.clearAll()
                host.session.setRlvaEnabled(rlvaEnabled)
            },
            onDisableRlva = { host.setRlvaEnabled(false) },
        )
        return
    }
    val sessionState by host.session.state.collectAsState()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val region by host.session.region.collectAsState()
    val nearby by host.session.nearby.collectAsState()
    val teleportHistory by host.session.teleportHistory.collectAsState()
    val mapServerUrl by host.session.mapServerUrl.collectAsState()
    val mapBlocks by host.session.mapBlocks.collectAsState()
    val trackedFriend by host.session.trackedFriendLocation.collectAsState()
    val terrainVersion by host.session.terrainVersion.collectAsState()
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val clipboard = LocalClipboard.current
    var destination by rememberSaveable { mutableStateOf("") }
    val pendingMapDest by host.pendingMapDestination.collectAsState()
    LaunchedEffect(pendingMapDest) {
        val target = pendingMapDest ?: return@LaunchedEffect
        destination = target.toCoordinatePath()
        host.consumePendingMapDestination()
    }
    val r = region
    if (r == null || r.handle == 0L) {
        Empty("Waiting for region data.")
        return
    }
    if (hideLocation) {
        RlvaLockedScreenPlaceholder(
            title = "Location Hidden",
            message = "Region location details are currently restricted by an active RLVa command (@showloc).",
            onEmergencyClear = {
                host.session.rlva.clearAll()
                host.session.setRlvaEnabled(rlvaEnabled)
            },
            onDisableRlva = { host.setRlvaEnabled(false) },
        )
        return
    }

    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val okColor = lp.ok
    val density = LocalDensity.current
    val subViewSelections by host.subViews.activeSubViews.collectAsState()
    val activeMapSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_MAP] ?: "world"
    val isMiniMap = activeMapSubView == "mini"
    val agentPos by host.session.agentPosition.collectAsState()
    val activeGridCacheKey by host.activeGridCacheKey.collectAsState()
    val tileBitmapCache = remember(activeGridCacheKey) { MapTileBitmapLruCache<ImageBitmap>(maxEntries = 64) }

    var viewport by remember(r.handle) {
        mutableStateOf(
            WorldMapViewport(
                centerGridX = r.gridX + 0.5f,
                centerGridY = r.gridY + 0.5f,
                tileSizePx = WorldMapViewport.DEFAULT_TILE_SIZE_PX,
            ),
        )
    }
    var canvasSize by remember { mutableStateOf(IntSize(400, 400)) }
    var selectedTarget by remember(r.handle) { mutableStateOf<MapTapResult.OnlineRegion?>(null) }
    var searchResults by remember { mutableStateOf<List<MapBlockInfo>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var lastSearchQuery by remember { mutableStateOf<String?>(null) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var activeSearchJob by remember { mutableStateOf<Job?>(null) }
    var showBookmarkDialog by remember { mutableStateOf(false) }
    var bookmarkNameInput by rememberSaveable { mutableStateOf("") }
    var bookmarkPinToFavorites by rememberSaveable { mutableStateOf(true) }

    val selectSearchResult: (MapBlockInfo) -> Unit = { block ->
        val target = MapScreenAccessibility.searchResultToTarget(block)
        viewport = MapScreenAccessibility.centerViewportOnBlock(viewport, block)
        selectedTarget = target
        val curZ = (host.session.agentPosition.value?.z ?: 30f).toInt()
        destination = "${block.name}/128/128/$curZ"
    }

    val triggerRegionSearch: (String, Boolean) -> Unit = { rawQuery, autoSelectFirst ->
        val query = rawQuery.trim()
        if (query.isEmpty()) {
            searchResults = emptyList()
            lastSearchQuery = null
            searchError = null
        } else {
            activeSearchJob?.cancel()
            activeSearchJob = scope.launch {
                isSearching = true
                searchError = null
                lastSearchQuery = query
                try {
                    var found: List<MapBlockInfo> = emptyList()
                    val dispatched = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { searchError = it },
                    ) {
                        found = host.session.searchRegionsByName(query, timeoutMs = 8_000L)
                    }
                    if (dispatched) {
                        searchResults = found
                        if (autoSelectFirst && found.isNotEmpty()) {
                            selectSearchResult(found.first())
                        }
                    } else {
                        searchResults = emptyList()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    searchError = e.message ?: "Region search failed"
                    searchResults = emptyList()
                } finally {
                    isSearching = false
                }
            }
        }
    }

    val pendingMapQuery by host.pendingMapRegionQuery.collectAsState()
    LaunchedEffect(pendingMapQuery) {
        val pending = host.consumePendingMapRegionQuery()
        if (!pending.isNullOrBlank()) {
            destination = pending
            triggerRegionSearch(pending, true)
        }
    }

    LaunchedEffect(trackedFriend?.friendId, trackedFriend?.status, trackedFriend?.updatedAtMs) {
        val loc = trackedFriend
        if (loc != null && loc.status == TrackedFriendLocation.Status.LOCATED) {
            viewport = MapScreenAccessibility.centerViewportOnTrackedFriend(viewport, loc)
        }
    }

    val visibleBounds = remember(viewport, canvasSize) {
        viewport.visibleGridBounds(
            widthPx = canvasSize.width.toFloat().coerceAtLeast(1f),
            heightPx = canvasSize.height.toFloat().coerceAtLeast(1f),
            paddingTiles = 1,
        )
    }

    // Debounced MapBlockRequest query (>= 150 ms) as the resident pans or zooms.
    LaunchedEffect(visibleBounds) {
        delay(WorldMapViewport.MAP_BLOCK_DEBOUNCE_MS)
        host.session.requestMapBlocks(
            minX = visibleBounds.minX,
            maxX = visibleBounds.maxX,
            minY = visibleBounds.minY,
            maxY = visibleBounds.maxY,
        )
    }

    val mapGridDescription = remember(r.name, r.gridX, r.gridY) {
        MapScreenAccessibility.formatMapGridDescription(r.name, r.gridX, r.gridY)
    }

    val localTerrainTile = remember(r.handle, terrainVersion, r.waterHeight, mapServerUrl) {
        if (mapServerUrl == null && host.session.heightmap.patchCount > 0) {
            val cacheKey = "${r.gridX},${r.gridY}:v$terrainVersion"
            tileBitmapCache.get(cacheKey) ?: run {
                val size = 128
                val pixels = MapTiles.renderTerrainTileArgb(
                    heights = host.session.heightmap.heights,
                    waterHeight = r.waterHeight ?: 20f,
                    size = size,
                )
                Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
                    .asImageBitmap()
                    .also { tileBitmapCache.put(cacheKey, it) }
            }
        } else {
            null
        }
    }

    val worldMapCanvas: @Composable (Modifier) -> Unit = { mod ->
        val tileDp = with(density) { viewport.tileSizePx.toDp() }
        val latestMapBlocks by rememberUpdatedState(mapBlocks)
        val latestViewport by rememberUpdatedState(viewport)
        val latestRegion by rememberUpdatedState(r)
        val currentRegionLabel = r.name?.trim()?.takeIf { it.isNotEmpty() } ?: "${r.gridX}, ${r.gridY}"
        val zoomPercent = MapScreenAccessibility.formatWorldMapZoomPercent(viewport.tileSizePx)
        val worldMapCanvasCd = stringResource(R.string.world_map_canvas_cd)
        val worldMapCanvasState = stringResource(
            R.string.world_map_canvas_state,
            currentRegionLabel,
            zoomPercent,
        )
        val panNorthLabel = stringResource(R.string.world_map_action_pan_north)
        val panSouthLabel = stringResource(R.string.world_map_action_pan_south)
        val panEastLabel = stringResource(R.string.world_map_action_pan_east)
        val panWestLabel = stringResource(R.string.world_map_action_pan_west)
        val zoomInLabel = stringResource(R.string.world_map_action_zoom_in)
        val zoomOutLabel = stringResource(R.string.world_map_action_zoom_out)
        val recenterLabel = stringResource(R.string.world_map_action_recenter)

        Box(
            modifier = mod
                .clip(MaterialTheme.shapes.medium)
                .border(1.dp, cs.outlineVariant, MaterialTheme.shapes.medium)
                .background(Color(MapTiles.WATER_COLOR))
                .clipToBounds()
                .semantics(
                    properties = MapScreenAccessibility.buildWorldMapCanvasSemantics(
                        canvasDescription = worldMapCanvasCd,
                        canvasState = worldMapCanvasState,
                        panNorthLabel = panNorthLabel,
                        panSouthLabel = panSouthLabel,
                        panEastLabel = panEastLabel,
                        panWestLabel = panWestLabel,
                        zoomInLabel = zoomInLabel,
                        zoomOutLabel = zoomOutLabel,
                        recenterLabel = recenterLabel,
                        onPanNorth = { viewport = viewport.panByRegions(0f, 1f) },
                        onPanSouth = { viewport = viewport.panByRegions(0f, -1f) },
                        onPanEast = { viewport = viewport.panByRegions(1f, 0f) },
                        onPanWest = { viewport = viewport.panByRegions(-1f, 0f) },
                        onZoomIn = { viewport = viewport.zoomBy(1.25f) },
                        onZoomOut = { viewport = viewport.zoomBy(0.8f) },
                        onRecenter = {
                            viewport = WorldMapViewport(
                                centerGridX = r.gridX + 0.5f,
                                centerGridY = r.gridY + 0.5f,
                                tileSizePx = WorldMapViewport.DEFAULT_TILE_SIZE_PX,
                            )
                            selectedTarget = null
                        },
                    ),
                )
                .testTag("world_map_canvas")
                .onSizeChanged { canvasSize = it }
                .pointerInput(r.handle) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        viewport = viewport.panByPixels(pan.x, pan.y).zoomBy(zoom)
                    }
                }
                .pointerInput(r.handle) {
                    detectTapGestures { offset ->
                        val curRegion = latestRegion
                        when (
                            val hit = latestViewport.resolveTap(
                                tapX = offset.x,
                                tapY = offset.y,
                                widthPx = size.width.toFloat(),
                                heightPx = size.height.toFloat(),
                                blocks = latestMapBlocks,
                                currentGridX = curRegion.gridX,
                                currentGridY = curRegion.gridY,
                                currentRegionName = curRegion.name,
                                currentAccess = curRegion.access,
                            )
                        ) {
                            is MapTapResult.OnlineRegion -> {
                                selectedTarget = hit
                                val curZ = (host.session.agentPosition.value?.z ?: 30f).toInt()
                                destination = "${hit.regionName}/${hit.localX.toInt()}/${hit.localY.toInt()}/$curZ"
                            }

                            is MapTapResult.OfflineWater -> {
                                selectedTarget = null
                                scope.launch {
                                    snack.showSnackbar("Offline / Water (${hit.gridX}, ${hit.gridY}) — teleport unavailable")
                                }
                            }
                        }
                    }
                },
        ) {
            // 1. Tile layer (mapGridSummarySemantics keeps TalkBack concise instead of traversing every tile)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .mapGridSummarySemantics(mapGridDescription),
            ) {
                val cw = canvasSize.width.toFloat().coerceAtLeast(1f)
                val ch = canvasSize.height.toFloat().coerceAtLeast(1f)
                val renderBounds = viewport.renderGridBounds(visibleBounds, maxHalfSpan = WorldMapViewport.MAX_RENDER_HALF_SPAN)
                val startX = renderBounds.minX
                val endX = renderBounds.maxX
                val startY = renderBounds.minY
                val endY = renderBounds.maxY

                for (gy in startY..endY) {
                    for (gx in startX..endX) {
                        val topLeft = viewport.gridToScreen(gx.toFloat(), (gy + 1).toFloat(), cw, ch)
                        val isCurrent = gx == r.gridX && gy == r.gridY
                        val block = mapBlocks[gx to gy]
                        val isOnline = isCurrent || MapTiles.isBlockOnline(block)
                        val tileUrl = if (isOnline) MapTiles.tileUrl(gx, gy, mapServerUrl) else null
                        val tileRegionName = block?.name?.takeIf { it.isNotBlank() }
                            ?: if (isCurrent) r.name?.takeIf { it.isNotBlank() } else null
                        val tileDescription = MapScreenAccessibility.formatTileContentDescription(
                            regionName = tileRegionName,
                            gridX = gx,
                            gridY = gy,
                            isCurrent = isCurrent,
                            isOnline = isOnline,
                        )
                        val selectTileCoords: (Float, Float) -> Unit = { localX, localY ->
                            if (isOnline) {
                                val resolvedName = tileRegionName ?: "Region $gx, $gy"
                                val resolvedAccess = block?.access ?: if (isCurrent) r.access else null
                                val hit = MapTapResult.OnlineRegion(
                                    gridX = gx,
                                    gridY = gy,
                                    localX = localX,
                                    localY = localY,
                                    regionName = resolvedName,
                                    access = resolvedAccess,
                                    regionHandle = MapScreenAccessibility.regionHandleForGrid(gx, gy),
                                )
                                selectedTarget = hit
                                val curZ = (host.session.agentPosition.value?.z ?: 30f).toInt()
                                destination = "${hit.regionName}/${hit.localX.toInt()}/${hit.localY.toInt()}/$curZ"
                            } else {
                                selectedTarget = null
                                scope.launch {
                                    snack.showSnackbar("Offline / Water ($gx, $gy) — teleport unavailable")
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .offset { IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()) }
                                .size(tileDp)
                                .border(
                                    width = if (isCurrent) 2.dp else 0.5.dp,
                                    color = if (isCurrent) cs.primary else cs.outlineVariant.copy(alpha = 0.3f),
                                )
                                .pointerInput(gx, gy, isOnline, block, r.handle) {
                                    detectTapGestures { offset ->
                                        val (localX, localY) = MapScreenAccessibility.tileTapToLocalCoords(
                                            tapX = offset.x,
                                            tapY = offset.y,
                                            tileWidth = size.width.toFloat(),
                                            tileHeight = size.height.toFloat(),
                                        )
                                        selectTileCoords(localX, localY)
                                    }
                                }
                                .semantics { contentDescription = tileDescription }
                                .clickable(
                                    enabled = isOnline,
                                    role = Role.Button,
                                    onClickLabel = "Select region center for teleport",
                                ) {
                                    selectTileCoords(128f, 128f)
                                }
                                .testTag("map_tile_${gx}_$gy"),
                        ) {
                            if (isOnline) {
                                when {
                                    tileUrl != null -> {
                                        AsyncImage(
                                            model = tileUrl,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }

                                    isCurrent && localTerrainTile != null -> {
                                        Image(
                                            bitmap = localTerrainTile,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }

                                    else -> {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(cs.surfaceContainerHigh),
                                        )
                                    }
                                }
                                if (viewport.tileSizePx >= 64f) {
                                    val regionLabel = block?.name?.takeIf { it.isNotBlank() }
                                        ?: if (isCurrent) r.name else null
                                    if (!regionLabel.isNullOrBlank()) {
                                        Text(
                                            text = regionLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = lp.onOverlayScrim,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(4.dp)
                                                .background(
                                                    lp.overlayScrim.copy(alpha = 0.78f),
                                                    MaterialTheme.shapes.extraSmall,
                                                )
                                                .padding(horizontal = 4.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            } else if (viewport.tileSizePx >= 96f && (gx + gy) % 2 == 0) {
                                Text(
                                    text = stringResource(R.string.world_map_offline_water),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant.copy(alpha = 0.42f),
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            }
                        }
                    }
                }
            }

            // 2. Live avatar radar dots, YOU reticle, tracked friend beacon, and selected destination pin
            val reticleHalo = cs.surface
            val reticleInk = cs.primary
            val friendBeaconInk = cs.tertiary
            val agentPosState = host.session.agentPosition.collectAsState()
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("map_center_reticle"),
            ) {
                val cw = size.width
                val ch = size.height

                // Nearby avatars rendered as glowing green dots on the current region
                for (a in nearby) {
                    val ax = r.gridX + (a.x / 256f).coerceIn(0f, 1f)
                    val ay = r.gridY + (a.y / 256f).coerceIn(0f, 1f)
                    val pt = viewport.gridToScreen(ax, ay, cw, ch)
                    drawCircle(reticleHalo, radius = 5.5f, center = pt)
                    drawCircle(okColor, radius = 3.8f, center = pt)
                }

                // Tracked friend live beacon ring
                val locatedFriend = trackedFriend?.takeIf { it.status == TrackedFriendLocation.Status.LOCATED }
                if (locatedFriend != null) {
                    val fx = locatedFriend.gridX + (locatedFriend.localX / 256f).coerceIn(0f, 1f)
                    val fy = locatedFriend.gridY + (locatedFriend.localY / 256f).coerceIn(0f, 1f)
                    val fPt = viewport.gridToScreen(fx, fy, cw, ch)
                    val beaconRadius = (viewport.tileSizePx * 0.16f).coerceIn(10f, 20f)
                    drawCircle(friendBeaconInk.copy(alpha = 0.22f), radius = beaconRadius * 1.45f, center = fPt)
                    drawCircle(reticleHalo, radius = beaconRadius, center = fPt, style = Stroke(width = 4.5f))
                    drawCircle(friendBeaconInk, radius = beaconRadius, center = fPt, style = Stroke(width = 2.5f))
                    drawCircle(friendBeaconInk, radius = 4f, center = fPt)
                }

                // Current avatar reticle
                val selfPos = agentPosState.value
                val selfGridX = r.gridX + (selfPos?.x?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
                val selfGridY = r.gridY + (selfPos?.y?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
                val selfPt = viewport.gridToScreen(selfGridX, selfGridY, cw, ch)
                val ringRadius = (viewport.tileSizePx * 0.14f).coerceIn(8f, 18f)
                val tickOuter = ringRadius * 1.5f
                val tickInner = ringRadius * 0.65f

                drawCircle(reticleHalo, radius = ringRadius, center = selfPt, style = Stroke(width = 4f))
                drawCircle(reticleInk, radius = ringRadius, center = selfPt, style = Stroke(width = 2f))
                drawCircle(reticleInk, radius = 3f, center = selfPt)

                val ticks = listOf(
                    Offset(selfPt.x - tickOuter, selfPt.y) to Offset(selfPt.x - tickInner, selfPt.y),
                    Offset(selfPt.x + tickInner, selfPt.y) to Offset(selfPt.x + tickOuter, selfPt.y),
                    Offset(selfPt.x, selfPt.y - tickOuter) to Offset(selfPt.x, selfPt.y - tickInner),
                    Offset(selfPt.x, selfPt.y + tickInner) to Offset(selfPt.x, selfPt.y + tickOuter),
                )
                for ((start, end) in ticks) {
                    drawLine(reticleHalo, start, end, strokeWidth = 3.5f, cap = StrokeCap.Round)
                    drawLine(reticleInk, start, end, strokeWidth = 1.75f, cap = StrokeCap.Round)
                }
            }

            // "YOU" badge anchored below current avatar reticle
            val badgeSelfPos = agentPosState.value
            val selfGridX = r.gridX + (badgeSelfPos?.x?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
            val selfGridY = r.gridY + (badgeSelfPos?.y?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
            val selfScreen = viewport.gridToScreen(
                selfGridX,
                selfGridY,
                canvasSize.width.toFloat().coerceAtLeast(1f),
                canvasSize.height.toFloat().coerceAtLeast(1f),
            )
            Surface(
                modifier = Modifier
                    .offset { IntOffset((selfScreen.x - 18f).roundToInt(), (selfScreen.y + 18f).roundToInt()) }
                    .testTag("map_center_badge"),
                shape = MaterialTheme.shapes.extraSmall,
                color = cs.primaryContainer,
                contentColor = cs.onPrimaryContainer,
                border = BorderStroke(1.dp, cs.onPrimaryContainer),
            ) {
                Text(
                    text = MapScreenAccessibility.CENTER_BADGE_LABEL,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    softWrap = false,
                )
            }

            // Live Friend Beacon Pin when a friend has been located via FindAgent
            trackedFriend?.takeIf { it.status == TrackedFriendLocation.Status.LOCATED }?.let { friendLoc ->
                val beaconPt = viewport.gridToScreen(
                    friendLoc.gridX + friendLoc.localX / 256f,
                    friendLoc.gridY + friendLoc.localY / 256f,
                    canvasSize.width.toFloat().coerceAtLeast(1f),
                    canvasSize.height.toFloat().coerceAtLeast(1f),
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .offset { IntOffset((beaconPt.x - 40f).roundToInt(), (beaconPt.y - 46f).roundToInt()) }
                        .testTag("map_friend_beacon"),
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = cs.tertiaryContainer,
                        contentColor = cs.onTertiaryContainer,
                        border = BorderStroke(1.dp, cs.tertiary),
                    ) {
                        Text(
                            text = friendLoc.friendName?.takeIf { it.isNotBlank() } ?: "—",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = cs.tertiaryContainer,
                        contentColor = cs.onTertiaryContainer,
                        border = BorderStroke(1.dp, cs.tertiary),
                        modifier = Modifier.size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Person,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // Highlighted Destination Pin when an online region is tapped
            selectedTarget?.let { target ->
                val pinPt = viewport.gridToScreen(
                    target.gridX + target.localX / 256f,
                    target.gridY + target.localY / 256f,
                    canvasSize.width.toFloat().coerceAtLeast(1f),
                    canvasSize.height.toFloat().coerceAtLeast(1f),
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .offset { IntOffset((pinPt.x - 40f).roundToInt(), (pinPt.y - 46f).roundToInt()) }
                        .testTag("map_destination_pin"),
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = cs.surfaceContainerHigh,
                        border = BorderStroke(1.dp, cs.primary),
                    ) {
                        Text(
                            text = target.regionName,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.LocationOn,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // 3. Floating Top-Right Vertical Zoom & Recenter Pill (48.dp touch targets per Stitch design)
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp),
                shape = MaterialTheme.shapes.medium,
                color = cs.surfaceContainer.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, cs.outlineVariant),
                tonalElevation = 4.dp,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = { viewport = viewport.zoomBy(1.25f) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("map_zoom_in"),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Zoom in")
                    }
                    HorizontalDivider(modifier = Modifier.width(36.dp), color = cs.outlineVariant)
                    IconButton(
                        onClick = { viewport = viewport.zoomBy(0.8f) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("map_zoom_out"),
                    ) {
                        Icon(Icons.Filled.Remove, contentDescription = "Zoom out")
                    }
                    HorizontalDivider(modifier = Modifier.width(36.dp), color = cs.outlineVariant)
                    IconButton(
                        onClick = {
                            viewport = WorldMapViewport(
                                centerGridX = r.gridX + 0.5f,
                                centerGridY = r.gridY + 0.5f,
                                tileSizePx = WorldMapViewport.DEFAULT_TILE_SIZE_PX,
                            )
                            selectedTarget = null
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("map_recenter"),
                    ) {
                        Icon(Icons.Filled.MyLocation, contentDescription = "Recenter map", tint = cs.primary)
                    }
                }
            }

            // 4. Accessible Directional Pan Step Controls (48.dp targets for keyboard & TalkBack)
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp),
                shape = MaterialTheme.shapes.medium,
                color = cs.surfaceContainer.copy(alpha = 0.90f),
                border = BorderStroke(1.dp, cs.outlineVariant),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { viewport = viewport.panByRegions(-1f, 0f) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("map_pan_west"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Pan west")
                    }
                    IconButton(
                        onClick = { viewport = viewport.panByRegions(0f, 1f) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("map_pan_north"),
                    ) {
                        Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Pan north")
                    }
                    IconButton(
                        onClick = { viewport = viewport.panByRegions(0f, -1f) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("map_pan_south"),
                    ) {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Pan south")
                    }
                    IconButton(
                        onClick = { viewport = viewport.panByRegions(1f, 0f) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("map_pan_east"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Pan east")
                    }
                }
            }
        }
    }

    val parsedDestination = remember(destination) { SlurlParser.parse(destination) }
    val triggerTeleport: () -> Unit = {
        scope.launch {
            val dest = SlurlParser.parse(destination)
            if (dest == null) {
                snack.showSnackbar("Enter a valid region name, Region/x/y/z, or SLurl")
                return@launch
            }
            try {
                val _ = runConnectedSessionAction(
                    session = host.session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                ) {
                    host.session.teleport(
                        dest.region,
                        dest.x.toFloat(),
                        dest.y.toFloat(),
                        dest.z.toFloat(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (host.session.teleportSession.value == null) {
                    snack.showSnackbar(e.message ?: "Teleport failed")
                }
            }
        }
    }

    val activeInspectorSheet: @Composable (Modifier) -> Unit = { mod ->
        Surface(
            modifier = mod,
            shape = layout.topSheetShape(),
            color = cs.surfaceContainerLow,
            border = BorderStroke(1.dp, cs.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Drag handle matching Stitch design
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(32.dp)
                        .height(4.dp)
                        .clip(layout.dragHandleShape())
                        .background(cs.outline.copy(alpha = 0.6f)),
                )

                if (!isConnected) {
                    SimulatorReconnectingBanner(testTag = "map_reconnecting_banner")
                }

                val sel = selectedTarget
                val agentPos by host.session.agentPosition.collectAsState()
                val curZ = (agentPos?.z ?: 30f).toInt()
                val headerTitle = sel?.regionName ?: (r.name ?: "—")
                val headerSubtitle = if (sel != null) {
                    "${sel.regionName} (${sel.localX.toInt()}, ${sel.localY.toInt()}, $curZ) · ${MapTiles.ratingName(sel.access)} · region ${sel.gridX}, ${sel.gridY}"
                } else {
                    val posText = if (agentPos != null) {
                        " (${agentPos!!.x.toInt()}, ${agentPos!!.y.toInt()}, ${agentPos!!.z.toInt()})"
                    } else {
                        ""
                    }
                    "${r.name ?: "—"}$posText · ${MapTiles.ratingName(r.access)} · region ${r.gridX}, ${r.gridY}"
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = headerTitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = headerSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    ThemedButton(
                        onClick = host::openPlacesDrawer,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("map_open_places_button"),
                    ) {
                        Icon(Icons.Filled.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.world_map_places))
                    }
                }

                // Tracked Friend Beacon Status & One-Tap Teleport Card (FindAgent)
                trackedFriend?.let { friendLoc ->
                    val friendDisplayName = friendLoc.friendName?.takeIf { it.isNotBlank() } ?: "—"
                    val friendRegionName = mapBlocks[friendLoc.gridX to friendLoc.gridY]?.name?.takeIf { it.isNotBlank() }
                        ?: if (friendLoc.gridX == r.gridX && friendLoc.gridY == r.gridY) {
                            r.name?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                        ?: "Region ${friendLoc.gridX}, ${friendLoc.gridY}"
                    val isUnavailable = friendLoc.status == TrackedFriendLocation.Status.UNAVAILABLE
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (isUnavailable) cs.errorContainer.copy(alpha = 0.45f) else cs.tertiaryContainer.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, if (isUnavailable) cs.error else cs.tertiary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(
                                if (isUnavailable) "map_friend_tracking_unavailable" else "map_friend_tracking_card",
                            ),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = friendDisplayName,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (isUnavailable) cs.onErrorContainer else cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val statusText = when (friendLoc.status) {
                                        TrackedFriendLocation.Status.SEARCHING -> stringResource(
                                            R.string.world_map_friend_locating,
                                            friendDisplayName,
                                        )

                                        TrackedFriendLocation.Status.UNAVAILABLE -> stringResource(
                                            R.string.world_map_friend_unavailable,
                                            friendDisplayName,
                                        )

                                        TrackedFriendLocation.Status.LOCATED -> "$friendRegionName (${friendLoc.localX.toInt()}, ${friendLoc.localY.toInt()}) · grid ${friendLoc.gridX}, ${friendLoc.gridY}"
                                    }
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isUnavailable) cs.onErrorContainer else cs.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { host.session.clearTrackedFriendLocation() },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("map_friend_tracking_dismiss"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.world_map_friend_dismiss),
                                    )
                                }
                            }
                            if (friendLoc.status == TrackedFriendLocation.Status.SEARCHING) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            } else if (friendLoc.status == TrackedFriendLocation.Status.LOCATED) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    ThemedButton(
                                        enabled = isConnected,
                                        onClick = {
                                            val tz = host.session.agentPosition.value?.z ?: 30f
                                            val label = "$friendRegionName (${friendLoc.localX.toInt()}, ${friendLoc.localY.toInt()}, ${tz.toInt()})"
                                            if (runConnectedSessionAction(
                                                    session = host.session,
                                                    disconnectedMessage = disconnectedMsg,
                                                    onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                                ) {
                                                    host.session.teleportByRegionHandle(
                                                        regionHandle = friendLoc.regionHandle,
                                                        x = friendLoc.localX,
                                                        y = friendLoc.localY,
                                                        z = tz,
                                                        destinationLabel = label,
                                                    )
                                                }
                                            ) {
                                                scope.launch { snack.showSnackbar("Teleporting to $friendDisplayName at $label") }
                                            }
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("map_friend_teleport_button"),
                                    ) {
                                        Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.world_map_friend_teleport, friendDisplayName),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    ThemedButton(
                                        enabled = isConnected,
                                        onClick = {
                                            val _ = runConnectedSessionAction(
                                                session = host.session,
                                                disconnectedMessage = disconnectedMsg,
                                                onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                            ) {
                                                host.session.findFriendOnMap(friendLoc.friendId)
                                            }
                                        },
                                        variant = ThemedButtonVariant.TONAL,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("map_friend_refresh_button"),
                                    ) {
                                        Icon(
                                            Icons.Filled.Refresh,
                                            contentDescription = stringResource(R.string.world_map_friend_refresh),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Compact SLurl Destination Bar + Find + Go + Copy SLurl
                val destinationError = if (destination.isNotBlank() && parsedDestination == null) {
                    "Enter a valid region name, Region/x/y/z, or SLurl"
                } else {
                    null
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedTextField(
                        value = destination,
                        onValueChange = { destination = it },
                        modifier = Modifier
                            .weight(1f)
                            .worldTextInputFocus(host.worldInput)
                            .linkpointFieldError(destinationError)
                            .testTag("map_destination_input"),
                        label = { Text(stringResource(R.string.world_map_teleport_to_region_or_slurl)) },
                        placeholder = { Text(stringResource(R.string.world_map_region_128_128_30_or)) },
                        isError = destinationError != null,
                        supportingText = if (destination.isNotBlank()) {
                            {
                                Text(
                                    text = parsedDestination?.let { "Destination: ${it.toDisplayLabel()}" }
                                        ?: destinationError.orEmpty(),
                                )
                            }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(
                            onGo = { if (destination.isNotBlank()) triggerTeleport() },
                        ),
                        singleLine = true,
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    val slurlToCopy = destination.trim().ifBlank {
                                        val pos = host.session.agentPosition.value
                                        val sx = pos?.x?.toInt() ?: 128
                                        val sy = pos?.y?.toInt() ?: 128
                                        val sz = pos?.z?.toInt() ?: 30
                                        "${r.name ?: "Region"}/$sx/$sy/$sz"
                                    }
                                    scope.launch {
                                        clipboard.setClipEntry(
                                            ClipData.newPlainText("SLurl", slurlToCopy).toClipEntry(),
                                        )
                                        snack.showSnackbar("Copied SLurl: $slurlToCopy")
                                    }
                                },
                                modifier = Modifier.testTag("map_copy_slurl"),
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy SLurl", modifier = Modifier.size(18.dp))
                            }
                        },
                    )
                    ThemedButton(
                        enabled = isConnected && destination.isNotBlank() && !isSearching,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("map_find_button"),
                        onClick = { triggerRegionSearch(destination, false) },
                    ) { Text(stringResource(R.string.world_map_find)) }
                    ThemedButton(
                        enabled = isConnected && destination.isNotBlank(),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("map_teleport_button"),
                        onClick = triggerTeleport,
                    ) { Text(stringResource(R.string.world_map_go)) }
                }

                // Live Region Search Results (Find)
                if (isSearching) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("map_search_loading"),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = stringResource(R.string.world_map_searching_regions),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                } else if (searchError != null) {
                    Text(
                        text = searchError!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.error,
                        modifier = Modifier.testTag("map_search_error"),
                    )
                } else if (searchResults.isNotEmpty()) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = cs.surfaceContainer,
                        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("map_search_results_list"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 196.dp)
                                .verticalScroll(rememberScrollState())
                                .selectableGroup(),
                        ) {
                            searchResults.forEachIndexed { idx, block ->
                                val isSelected = sel != null && sel.gridX == block.x && sel.gridY == block.y
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 52.dp)
                                        .background(
                                            if (isSelected) cs.primaryContainer.copy(alpha = 0.16f) else Color.Transparent,
                                        )
                                        .selectable(
                                            selected = isSelected,
                                            role = Role.RadioButton,
                                            onClick = { selectSearchResult(block) },
                                        )
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                        .testTag("map_search_result_${block.x}_${block.y}"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = block.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isSelected) cs.primary else cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${MapTiles.ratingName(block.access)} · ${MapScreenAccessibility.formatResidentCount(block.agents)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Filled.CheckCircle,
                                            contentDescription = "Selected region",
                                            tint = cs.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                if (idx < searchResults.lastIndex) {
                                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f))
                                }
                            }
                        }
                    }
                } else if (lastSearchQuery != null) {
                    Text(
                        text = stringResource(R.string.world_map_no_regions_found, lastSearchQuery!!),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("map_search_no_results"),
                    )
                }

                // Selected online region one-tap Teleport CTA
                if (sel != null) {
                    ThemedButton(
                        enabled = isConnected,
                        onClick = {
                            val tz = host.session.agentPosition.value?.z ?: 30f
                            val label = "${sel.regionName} (${sel.localX.toInt()}, ${sel.localY.toInt()}, ${tz.toInt()})"
                            if (runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                ) {
                                    host.session.teleportByRegionHandle(
                                        regionHandle = sel.regionHandle,
                                        x = sel.localX,
                                        y = sel.localY,
                                        z = tz,
                                        destinationLabel = label,
                                    )
                                }
                            ) {
                                scope.launch { snack.showSnackbar("Teleporting to $label") }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("map_selected_teleport_button"),
                    ) {
                        Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.world_map_teleport_to, sel.regionName))
                    }
                }

                // Teleport History (Back / Fwd) + Teleport Home
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = 8.dp,
                    verticalSpacing = 8.dp,
                ) {
                    ThemedButton(
                        enabled = isConnected && teleportHistory.canGoBack,
                        onClick = {
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                            ) {
                                host.session.teleportBack()
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("map_teleport_back_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.world_map_back))
                    }
                    ThemedButton(
                        enabled = isConnected && teleportHistory.canGoForward,
                        onClick = {
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                            ) {
                                host.session.teleportForward()
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("map_teleport_forward_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.world_map_fwd))
                    }
                    ThemedButton(
                        enabled = isConnected,
                        onClick = {
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                            ) {
                                host.session.teleportHome()
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("map_teleport_home_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.world_map_teleport_home))
                    }
                }

                // World Anchor Actions: Set Home & Bookmark (Create Landmark)
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = 8.dp,
                    verticalSpacing = 8.dp,
                ) {
                    ThemedButton(
                        enabled = isConnected,
                        onClick = {
                            var ok = false
                            if (runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                ) {
                                    ok = host.session.setHomeHere()
                                }
                            ) {
                                scope.launch {
                                    snack.showSnackbar(if (ok) "Home location set to current position" else "Could not set Home location")
                                }
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("map_set_home_button"),
                        variant = ThemedButtonVariant.TONAL,
                    ) {
                        Icon(Icons.Filled.PushPin, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.world_map_set_home))
                    }
                    ThemedButton(
                        enabled = isConnected,
                        onClick = {
                            val pos = host.session.agentPosition.value
                            val px = (pos?.x ?: 128f).toInt()
                            val py = (pos?.y ?: 128f).toInt()
                            val pz = (pos?.z ?: 30f).toInt()
                            val simName = r.name?.takeIf { it.isNotBlank() } ?: "Region"
                            val parcelName = host.session.parcel.value?.name?.takeIf { it.isNotBlank() }
                            bookmarkNameInput = if (parcelName != null) {
                                "$parcelName, $simName ($px, $py, $pz)"
                            } else {
                                "$simName ($px, $py, $pz)"
                            }
                            bookmarkPinToFavorites = true
                            showBookmarkDialog = true
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("map_create_landmark_button"),
                        variant = ThemedButtonVariant.TONAL,
                    ) {
                        Icon(Icons.Filled.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.world_map_bookmark))
                    }
                }

                SnackbarHost(snack)
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(12.dp)) {
        val availW = maxWidth
        val availH = maxHeight
        if (isMiniMap) {
            val miniTileUrl = remember(r.gridX, r.gridY, mapServerUrl) {
                MapTiles.tileUrl(r.gridX, r.gridY, mapServerUrl)
            }
            val posX = (agentPos?.x ?: 128f).roundToInt().coerceIn(0, 255)
            val posY = (agentPos?.y ?: 128f).roundToInt().coerceIn(0, 255)
            val posZ = (agentPos?.z ?: 30f).roundToInt()
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .testTag("map_mini_view"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ThemedToolPanel(
                    title = stringResource(R.string.world_map_mini_title, r.name.orEmpty()),
                    subtitle = stringResource(R.string.world_map_mini_coords, posX, posY, posZ),
                    accentColor = cs.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp),
                ) {
                    if (!isConnected) {
                        SimulatorReconnectingBanner(testTag = "map_reconnecting_banner")
                    }
                    val miniSize = minOf(availW - 48.dp, 320.dp).coerceAtLeast(200.dp)
                    Box(
                        modifier = Modifier
                            .size(miniSize)
                            .align(Alignment.CenterHorizontally)
                            .clip(MaterialTheme.shapes.medium)
                            .border(1.dp, cs.outlineVariant, MaterialTheme.shapes.medium)
                            .background(Color(MapTiles.WATER_COLOR))
                            .testTag("map_mini_canvas"),
                    ) {
                        when {
                            miniTileUrl != null -> {
                                AsyncImage(
                                    model = miniTileUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }

                            localTerrainTile != null -> {
                                Image(
                                    bitmap = localTerrainTile,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }

                            else -> {
                                Box(Modifier.fillMaxSize().background(cs.surfaceContainerHigh))
                            }
                        }
                        val reticleHalo = cs.surface
                        val reticleInk = cs.primary
                        Canvas(Modifier.fillMaxSize()) {
                            val cw = size.width
                            val ch = size.height
                            for (a in nearby) {
                                val ax = (a.x / 256f).coerceIn(0f, 1f) * cw
                                val ay = (1f - (a.y / 256f).coerceIn(0f, 1f)) * ch
                                drawCircle(reticleHalo, radius = 5.5f, center = Offset(ax, ay))
                                drawCircle(okColor, radius = 3.8f, center = Offset(ax, ay))
                            }
                            val sx = (posX / 256f).coerceIn(0f, 1f) * cw
                            val sy = (1f - (posY / 256f).coerceIn(0f, 1f)) * ch
                            val selfPt = Offset(sx, sy)
                            drawCircle(reticleHalo, radius = 10f, center = selfPt, style = Stroke(width = 3.5f))
                            drawCircle(reticleInk, radius = 10f, center = selfPt, style = Stroke(width = 2f))
                            drawCircle(reticleInk, radius = 3f, center = selfPt)
                        }
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(6.dp),
                            shape = MaterialTheme.shapes.extraSmall,
                            color = lp.overlayScrim.copy(alpha = 0.78f),
                        ) {
                            Text(
                                text = stringResource(R.string.world_map_mini_north),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = lp.onOverlayScrim,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(6.dp),
                            shape = MaterialTheme.shapes.extraSmall,
                            color = cs.surface.copy(alpha = 0.90f),
                            border = BorderStroke(1.dp, cs.outlineVariant),
                        ) {
                            Text(
                                text = pluralStringResource(R.plurals.world_map_mini_status, nearby.size, nearby.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 8.dp,
                    ) {
                        ThemedButton(
                            onClick = {
                                viewport = WorldMapViewport(
                                    centerGridX = r.gridX + 0.5f,
                                    centerGridY = r.gridY + 0.5f,
                                    tileSizePx = WorldMapViewport.DEFAULT_TILE_SIZE_PX,
                                )
                                selectedTarget = null
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("map_mini_recenter_button"),
                            variant = ThemedButtonVariant.TONAL,
                        ) {
                            Icon(Icons.Filled.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.world_map_mini_recenter))
                        }
                        ThemedButton(
                            enabled = isConnected,
                            onClick = {
                                val _ = runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                ) {
                                    host.session.teleportHome()
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("map_mini_home_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.world_map_mini_home))
                        }
                        ThemedButton(
                            enabled = isConnected,
                            onClick = {
                                bookmarkNameInput = r.name.orEmpty()
                                showBookmarkDialog = true
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("map_mini_bookmark_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(Icons.Filled.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.world_map_mini_bookmark))
                        }
                    }
                }
                SnackbarHost(snack)
            }
        } else if (availW >= 600.dp) {
            Row(
                Modifier
                    .fillMaxSize()
                    .testTag("map_world_view"),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                worldMapCanvas(Modifier.weight(1.15f).fillMaxHeight())
                activeInspectorSheet(Modifier.weight(0.85f).verticalScroll(rememberScrollState()))
            }
        } else {
            val mapHeight = (availH * 0.52f).coerceAtLeast(240.dp)
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .testTag("map_world_view"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                worldMapCanvas(Modifier.fillMaxWidth().height(mapHeight))
                activeInspectorSheet(Modifier.fillMaxWidth())
            }
        }
    }

    if (showBookmarkDialog) {
        AlertDialog(
            onDismissRequest = { showBookmarkDialog = false },
            shape = LocalLinkpointLook.current.panelShape,
            modifier = Modifier.testTag("map_bookmark_dialog"),
            icon = { Icon(Icons.Filled.BookmarkAdd, contentDescription = null) },
            title = { Text(stringResource(R.string.world_map_bookmark_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ThemedTextField(
                        value = bookmarkNameInput,
                        onValueChange = { bookmarkNameInput = it },
                        label = { Text(stringResource(R.string.world_map_bookmark_name_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("map_bookmark_name_input"),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .toggleable(
                                value = bookmarkPinToFavorites,
                                role = Role.Switch,
                                onValueChange = { bookmarkPinToFavorites = it },
                            )
                            .testTag("map_bookmark_pin_switch"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.world_map_bookmark_pin_to_favorites),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        ThemedSwitch(
                            checked = bookmarkPinToFavorites,
                            onCheckedChange = null,
                        )
                    }
                }
            },
            confirmButton = {
                ThemedButton(
                    enabled = isConnected,
                    onClick = {
                        val pinned = bookmarkPinToFavorites
                        var id: java.util.UUID? = null
                        if (runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                            ) {
                                id = host.session.createLandmarkHere(
                                    customName = bookmarkNameInput,
                                    addToFavorites = pinned,
                                )
                            }
                        ) {
                            showBookmarkDialog = false
                            scope.launch {
                                snack.showSnackbar(
                                    when {
                                        id == null -> "Could not create landmark"
                                        pinned -> "Landmark saved and pinned to Favorites"
                                        else -> "Landmark created in Inventory"
                                    },
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("map_bookmark_save_button"),
                ) {
                    Text(stringResource(R.string.world_map_bookmark_save))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { showBookmarkDialog = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}
