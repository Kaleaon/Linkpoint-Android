package app.linkpoint.viewer.ui

import android.content.ClipData
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.MapItemInfo
import app.linkpoint.core.net.MapItemType
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.LocalCoordinates
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MAP_LABEL_SCRIM_ALPHA
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.PipBoyMapTerrainScrimOverlay
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.drawPipBoyMapScopeOverlay
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.pipBoyMapBackdropColor
import app.linkpoint.viewer.ui.components.pipBoyTacticalPanelFrame
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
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
    var showBookmarkDialog by mutableStateOf(false)
    var landmarkQrToShare by mutableStateOf<Pair<String, String>?>(null)
    var landmarkToEdit by mutableStateOf<Pair<InventoryItem, InventoryItem>?>(null)
    var landmarkToDelete by mutableStateOf<Pair<InventoryItem, InventoryItem>?>(null)
    var isMutatingLandmark by mutableStateOf(false)
    var overlayLayers by mutableStateOf(initialOverlayLayers)
    var showLegendSheet by mutableStateOf(false)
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
internal fun WorldMapTileStatusPill(
    status: WorldMapTileStatus,
    zoomLevel: Int,
    modifier: Modifier = Modifier,
) {
    if (status == WorldMapTileStatus.HIDDEN) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val isUnavailable = status == WorldMapTileStatus.CDN_UNREACHABLE
    val borderColor = if (isUnavailable) cs.secondary else cs.outlineVariant
    val textColor = if (isUnavailable) cs.secondary else cs.onSurface
    val statusText = if (isUnavailable) {
        stringResource(R.string.world_map_tile_status_cdn_unreachable)
    } else {
        stringResource(R.string.world_map_tile_status_live, zoomLevel)
    }
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        containerColor = cs.hudOverlaySurface(look),
        borderColor = borderColor,
        modifier = modifier
            .semantics(mergeDescendants = true) {}
            .linkpointPoliteStatus()
            .testTag("map_tile_status_pill"),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.listSpacing,
                vertical = LocalLinkpointLook.current.densityTokens.microSpacing,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            if (isUnavailable) {
                Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    tint = cs.secondary,
                    modifier = Modifier.size(14.dp),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(look.hudStatusIndicatorShape)
                        .background(cs.primary),
                )
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = look.monoFontFamily,
                    fontWeight = FontWeight.Medium,
                ),
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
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
    val inventoryState by host.session.inventory.collectAsStateWithLifecycle()
    val activeBeacon by host.activeBeacon.collectAsStateWithLifecycle()
    val trackedFriend by host.session.trackedFriendLocation.collectAsStateWithLifecycle()
    val teleportState by host.session.teleportSession.collectAsStateWithLifecycle()
    val accountMaturity by host.session.accountMaturity.collectAsStateWithLifecycle()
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
    var bookmarkNameInput by rememberSaveable { mutableStateOf("") }
    var bookmarkPinToFavorites by rememberSaveable { mutableStateOf(true) }
    with(uiState) {
        LaunchedEffect(minTileSizePx) {
            if (viewport.tileSizePx < minTileSizePx) {
                viewport = viewport.copy(tileSizePx = minTileSizePx)
            }
        }
        val landmarkUpdatedMsg = stringResource(R.string.world_places_landmark_updated)
        val landmarkUpdateFailedMsg = stringResource(R.string.world_places_landmark_update_failed)
        val landmarkDeletedMsg = stringResource(R.string.world_places_landmark_deleted)
        val landmarkDeleteFailedMsg = stringResource(R.string.world_places_landmark_delete_failed)
        val landmarkUnresolvedMsg = stringResource(R.string.world_places_landmark_unresolved)
        val landmarkReadOnlyMsg = stringResource(R.string.world_places_landmark_readonly)

        val tileSpan = MapTiles.tileSpan(worldZoomLevel)
        val effectiveViewport = remember(viewport, tileSpan) {
            if (tileSpan == 1) viewport else viewport.copy(tileSizePx = viewport.tileSizePx / tileSpan.toFloat())
        }

        val applyWorldZoom: (Float) -> Unit = { factor ->
            if (factor.isFinite() && factor > 0f) {
                val effectiveMax = maxOf(WorldMapViewport.MAX_TILE_SIZE_PX, minTileSizePx)
                val proposed = viewport.tileSizePx * factor
                when {
                    proposed < minTileSizePx && worldZoomLevel < 4 -> {
                        worldZoomLevel += 1
                        viewport = viewport.copy(
                            tileSizePx = (proposed * 2f).coerceIn(minTileSizePx, effectiveMax),
                        )
                    }

                    proposed > effectiveMax && worldZoomLevel > 1 -> {
                        worldZoomLevel -= 1
                        viewport = viewport.copy(
                            tileSizePx = (proposed / 2f).coerceIn(minTileSizePx, effectiveMax),
                        )
                    }

                    else -> {
                        viewport = viewport.zoomBy(factor, minTileSizePx = minTileSizePx)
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
            inventoryState,
            activeLocaleTags,
            defaultLocale,
        ) {
            WorldMapLandmarksLogic.buildDisplayList(
                resolved = resolvedLandmarks,
                favorites = favoriteLandmarks,
                allLandmarks = allLandmarks,
                inv = inventoryState,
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
            coordXInput = x.roundToInt().coerceIn(
                MapScreenAccessibility.MIN_OVERRIDE_XY.toInt(),
                MapScreenAccessibility.MAX_OVERRIDE_XY.toInt(),
            ).toString()
            coordYInput = y.roundToInt().coerceIn(
                MapScreenAccessibility.MIN_OVERRIDE_XY.toInt(),
                MapScreenAccessibility.MAX_OVERRIDE_XY.toInt(),
            ).toString()
            coordZInput = z.roundToInt().coerceIn(
                MapScreenAccessibility.MIN_OVERRIDE_Z.toInt(),
                MapScreenAccessibility.MAX_OVERRIDE_Z.toInt(),
            ).toString()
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
                triggerRegionSearch(regionToken, false)
            } else if (raw.isEmpty() && userTypedSearchQuery != null) {
                searchResults = emptyList()
                lastSearchQuery = null
                searchError = null
            }
        }

        val pendingMapDest by host.pendingMapDestination.collectAsStateWithLifecycle()
        LaunchedEffect(pendingMapDest) {
            val target = pendingMapDest ?: return@LaunchedEffect
            destination = target.toCoordinatePath()
            syncSelectedCoords(target.x.toFloat(), target.y.toFloat(), target.z.toFloat())
            host.consumePendingMapDestination()
            if (target.region.isNotBlank()) {
                triggerRegionSearch(target.region, true, preserveDestination = target)
            }
        }

        val pendingMapQuery by host.pendingMapRegionQuery.collectAsStateWithLifecycle()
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

        val visibleBounds = remember(effectiveViewport, canvasSize, tileSpan) {
            effectiveViewport.visibleGridBounds(
                widthPx = canvasSize.width.toFloat().coerceAtLeast(1f),
                heightPx = canvasSize.height.toFloat().coerceAtLeast(1f),
                paddingTiles = tileSpan,
            )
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

        // Persisted World Map overlay layer toggles & legend sheet visibility.
        val updateOverlayLayers: ((WorldMapOverlayLayers) -> WorldMapOverlayLayers) -> Unit = { transform ->
            val next = transform(overlayLayers)
            overlayLayers = next
            WorldMapOverlayLayers.saveToPrefs(host.prefs, next)
        }
        val activeMapItemTypes = remember(overlayLayers) { overlayLayers.activeMapItemTypes() }

        // Load detailed sim info (agent dots, telehubs, infohubs, land sales, events) for selected/current region.
        val inspectedRegionHandle = selectedTarget?.regionHandle ?: r.handle
        LaunchedEffect(inspectedRegionHandle, activeMapItemTypes) {
            if (activeMapItemTypes.isNotEmpty()) {
                val _ = host.session.requestRegionMapItems(
                    regionHandle = inspectedRegionHandle,
                    itemTypes = activeMapItemTypes,
                )
            }
        }
        val sharedTerrainBitmap = if (mapServerUrl == null) {
            host.terrainTileBitmap.collectAsStateWithLifecycle().value
        } else {
            null
        }
        val sharedTerrainTile: ImageBitmap? = remember(sharedTerrainBitmap) {
            sharedTerrainBitmap?.asImageBitmap()
        }
        val localTerrainTile = remember(r.gridX, r.gridY, mapServerUrl, sharedTerrainTile) {
            if (mapServerUrl == null) {
                val cacheKey = localTerrainTileCacheKey(r.gridX, r.gridY)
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
        val latestRegion by rememberUpdatedState(r)
        val onSelectTile: (MapTapResult) -> Unit = remember(host, scope, snack) {
            { hit ->
                when (hit) {
                    is MapTapResult.OnlineRegion -> {
                        selectedTarget = hit
                        val curRegion = latestRegion
                        val hitBlock = latestMapBlocks[hit.gridX to hit.gridY]
                        val landingZ = MapScreenAccessibility.resolveLandingAltitude(
                            isSameRegion = hit.gridX == curRegion.gridX && hit.gridY == curRegion.gridY,
                            agentZ = host.session.agentPosition.value?.z,
                            targetWaterHeight = hitBlock?.waterHeight,
                        )
                        syncSelectedCoords(hit.localX, hit.localY, landingZ)
                        destination = "${hit.regionName}/${hit.localX.toInt()}/${hit.localY.toInt()}/${landingZ.toInt()}"
                    }

                    is MapTapResult.OfflineWater -> {
                        selectedTarget = null
                        scope.launch {
                            snack.showSnackbar(context.getString(R.string.world_map_offline_water_unavailable, hit.gridX, hit.gridY))
                        }
                    }
                }
            }
        }

        val parsedLocalCoords = remember(destination) { SlurlParser.parseLocalCoordinates(destination) }
        val parsedDestination = remember(destination, parsedLocalCoords) {
            if (parsedLocalCoords != null) null else SlurlParser.parse(destination)
        }
        val applyLocalCoordinateJump: (LocalCoordinates) -> Unit = { coords ->
            val currentSel = selectedTarget
            val baseTarget = currentSel ?: MapTapResult.OnlineRegion(
                gridX = r.gridX,
                gridY = r.gridY,
                localX = coords.x.toFloat(),
                localY = coords.y.toFloat(),
                regionName = r.name?.takeIf { it.isNotBlank() }
                    ?: mapBlocks[r.gridX to r.gridY]?.name?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.world_map_region_generic_fallback),
                regionHandle = r.handle,
                access = r.access,
            )
            val focusedTarget = baseTarget.copy(
                localX = coords.x.toFloat(),
                localY = coords.y.toFloat(),
            )
            viewport = viewport.copy(
                centerGridX = focusedTarget.gridX + focusedTarget.localX / 256f,
                centerGridY = focusedTarget.gridY + focusedTarget.localY / 256f,
            )
            selectedTarget = focusedTarget
            syncSelectedCoords(coords.x.toFloat(), coords.y.toFloat(), coords.z.toFloat())
            destination = "${focusedTarget.regionName}/${coords.x}/${coords.y}/${coords.z}"
            activeSearchJob?.cancel()
            isSearching = false
            searchResults = emptyList()
            lastSearchQuery = null
            searchError = null
            userTypedSearchQuery = null
        }
        val openBookmarkDialog: () -> Unit = {
            bookmarkNameInput = buildMapBookmarkDefaultName(
                context = context,
                region = r,
                agentPosition = host.session.agentPosition.value,
                parcelName = host.session.parcel.value?.name,
            )
            bookmarkPinToFavorites = true
            showBookmarkDialog = true
        }
        val triggerTeleport: () -> Unit = {
            scope.launch {
                val localCoords = SlurlParser.parseLocalCoordinates(destination)
                val dest = if (localCoords != null) {
                    val targetRegionName = selectedTarget?.regionName?.takeIf { it.isNotBlank() }
                        ?: r.name?.takeIf { it.isNotBlank() }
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
                    snack = snack,
                    isCompactPortrait = compactPortrait,
                    showFloatingSearch = showFloatingSearch,
                    reservedBottomDp = reservedBottomDp,
                    isConnected = isConnected,
                    destination = destination,
                    parsedDestination = parsedDestination,
                    parsedLocalCoordinates = parsedLocalCoords,
                    onJumpToCoordinates = applyLocalCoordinateJump,
                    onUserSearchInputChange = { updated ->
                        destination = updated
                        userTypedSearchQuery = updated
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
                    inventoryState = inventoryState,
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
                    onBookmarkNameInputChange = { bookmarkNameInput = it },
                    onBookmarkPinToFavoritesChange = { bookmarkPinToFavorites = it },
                    isCompactPortrait = compactPortrait,
                    isExpanded = if (compactPortrait) isInspectorExpanded else true,
                    onExpandedChange = { isInspectorExpanded = it },
                    expandedMaxHeight = expandedMaxHeight,
                )
            }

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
            val useTwoPaneMap = windowLayoutClass.canUseInternalTwoPaneSplit(availW, splitSelection)
            if (isMiniMap) {
                Box(Modifier.fillMaxSize()) {
                    worldMapCanvas(Modifier.fillMaxSize(), !useTwoPaneMap, false, 0f)
                    MiniMapView(
                        availW = availW,
                        region = r,
                        mapServerUrl = mapServerUrl,
                        localTerrainTile = localTerrainTile,
                        mapTileLoader = host.mapTileLoader,
                        isConnected = isConnected,
                        agentPositionFlow = host.session.agentPosition,
                        nearbyFlow = host.session.nearby,
                        headingDegreesFlow = host.session.headingDegrees,
                        drawDistanceMetersFlow = host.drawDistanceMeters,
                        hideLocation = hideLocation,
                        snack = snack,
                        onRecenter = {
                            viewport = WorldMapViewport(
                                centerGridX = r.gridX + 0.5f,
                                centerGridY = r.gridY + 0.5f,
                                tileSizePx = defaultTileSizePx,
                            )
                            selectedTarget = null
                        },
                        onTeleportHome = {
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                            ) {
                                host.session.teleportHome()
                            }
                        },
                        onBookmark = openBookmarkDialog,
                        modifier = Modifier
                            .align(if (useTwoPaneMap) Alignment.TopEnd else Alignment.BottomCenter)
                            .padding(PaddingValues(LocalLinkpointDensity.current.cardPadding).withShellOverlayBottom())
                            .safeBottomBarPadding(),
                    )
                }
            } else if (useTwoPaneMap) {
                Row(
                    Modifier
                        .fillMaxSize()
                        .padding(PaddingValues(LocalLinkpointDensity.current.cardPadding).withShellOverlayBottom())
                        .testTag("map_world_view"),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                ) {
                    worldMapCanvas(Modifier.weight(1.15f).fillMaxHeight(), false, false, 0f)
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
                                    .heightIn(max = twoPaneRecoveryMaxHeight)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                renderTeleportRecoverySheet(activeTeleportFailure, Modifier.fillMaxWidth())
                            }
                        }
                        activeInspectorSheet(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            false,
                            Dp.Unspecified,
                        )
                    }
                }
            } else {
                val showPortraitBottomChrome = MapScreenAccessibility.shouldShowPortraitBottomChrome(availH.value)
                val reservedBottomDp = if (showPortraitBottomChrome) 68f else 0f
                val expandedMaxHeight = MapScreenAccessibility.computeExpandedInspectorMaxHeightDp(availH.value).dp
                val portraitRecoveryMaxHeight = if (availH < 360.dp) {
                    (availH - 180.dp).coerceAtLeast(96.dp)
                } else {
                    (availH * 0.42f).coerceIn(140.dp, 320.dp)
                }
                Column(
                    Modifier
                        .fillMaxSize()
                        .imePadding()
                        .testTag("map_world_view"),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        worldMapCanvas(Modifier.fillMaxSize(), true, true, reservedBottomDp)
                        if (showPortraitBottomChrome || isInspectorExpanded) {
                            activeInspectorSheet(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth(),
                                true,
                                expandedMaxHeight,
                            )
                        }
                        LinkpointSnackbarHost(
                            hostState = snack,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                // guardrail-allow-literal-padding: portrait bottom chrome snackbar clearance
                                .padding(
                                    horizontal = LocalLinkpointDensity.current.screenPadding,
                                    vertical = if (showPortraitBottomChrome) {
                                        72.dp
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
                                .padding(
                                    start = LocalLinkpointDensity.current.screenPadding,
                                    end = LocalLinkpointDensity.current.screenPadding,
                                    top = LocalLinkpointDensity.current.listSpacing,
                                    bottom = LocalLinkpointDensity.current.listSpacing,
                                )
                                .heightIn(max = portraitRecoveryMaxHeight)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            renderTeleportRecoverySheet(activeTeleportFailure, Modifier.fillMaxWidth())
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

        if (showBookmarkDialog) {
            MapBookmarkDialog(
                host = host,
                isConnected = isConnected,
                disconnectedMsg = disconnectedMsg,
                scope = scope,
                snack = snack,
                bookmarkNameInput = bookmarkNameInput,
                onBookmarkNameInputChange = { bookmarkNameInput = it },
                bookmarkPinToFavorites = bookmarkPinToFavorites,
                onBookmarkPinToFavoritesChange = { bookmarkPinToFavorites = it },
                onDismiss = { showBookmarkDialog = false },
            )
        }

        MapScreenDialogs(
            host = host,
            context = context,
            uiState = uiState,
            isConnected = isConnected,
            disconnectedMsg = disconnectedMsg,
            scope = scope,
            snack = snack,
            clipboard = clipboard,
            jumpGridXInput = jumpGridXInput,
            onJumpGridXInputChange = { jumpGridXInput = it },
            jumpGridYInput = jumpGridYInput,
            onJumpGridYInputChange = { jumpGridYInput = it },
            landmarkUpdatedMsg = landmarkUpdatedMsg,
            landmarkUpdateFailedMsg = landmarkUpdateFailedMsg,
            landmarkDeletedMsg = landmarkDeletedMsg,
            landmarkDeleteFailedMsg = landmarkDeleteFailedMsg,
        )
    }
}

private fun buildMapBookmarkDefaultName(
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

private fun applyMapSearchSelection(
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

private fun launchMapRegionSearch(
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
            uiState.searchError = e.toUserFacingError(context, fallbackResId = R.string.world_map_region_search_failed)
            uiState.searchResults = emptyList()
        } finally {
            uiState.isSearching = false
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
        borderColor = cs.outlineVariant,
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
                    icon = Icons.Filled.BookmarkAdd,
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

@Composable
private fun MapInspectorSheet(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    modifier: Modifier,
    isConnected: Boolean,
    disconnectedMsg: String,
    r: RegionInfo,
    teleportHistory: TeleportHistoryState,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksFetchedAtMs: Long,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    inventoryState: InventoryState,
    activeBeacon: WorldBeacon?,
    trackedFriend: TrackedFriendLocation?,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    clipboard: androidx.compose.ui.platform.Clipboard,
    destination: String,
    onDestinationChange: (String) -> Unit,
    parsedDestination: SlurlDestination?,
    parsedLocalCoordinates: LocalCoordinates? = null,
    onJumpToCoordinates: (LocalCoordinates) -> Unit = {},
    triggerTeleport: () -> Unit,
    triggerRegionSearch: (String, Boolean, SlurlDestination?) -> Unit,
    selectSearchResult: (MapBlockInfo, SlurlDestination?) -> Unit,
    minTileSizePx: Float,
    onWorldZoomLevelChange: (Int) -> Unit,
    activeInspectorTab: String,
    onActiveInspectorTabChange: (String) -> Unit,
    landmarkUnresolvedMsg: String,
    landmarkReadOnlyMsg: String,
    displayLandmarks: List<ResolvedLandmark>,
    syncSelectedCoords: (Float, Float, Float) -> Unit,
    activeMapItemTypes: List<Int>,
    onBookmarkNameInputChange: (String) -> Unit,
    onBookmarkPinToFavoritesChange: (Boolean) -> Unit,
    isCompactPortrait: Boolean = false,
    isExpanded: Boolean = true,
    onExpandedChange: (Boolean) -> Unit = {},
    expandedMaxHeight: Dp = Dp.Unspecified,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val mod = modifier
    with(uiState) {
        val sel = selectedTarget
        val selIsSameRegion = sel != null && sel.gridX == r.gridX && sel.gridY == r.gridY
        val selBlock = sel?.let { mapBlocks[it.gridX to it.gridY] }
        val defaultSelectedZ = remember(sel, selIsSameRegion, selBlock?.waterHeight) {
            if (sel != null) {
                MapScreenAccessibility.resolveLandingAltitude(
                    isSameRegion = selIsSameRegion,
                    agentZ = snapshotAgentZ(host),
                    targetWaterHeight = selBlock?.waterHeight,
                )
            } else {
                SlurlParser.DEFAULT_Z.toFloat()
            }
        }
        val resolvedX = if (sel != null) {
            MapScreenAccessibility.parseCoordinateOverride(coordXInput, sel.localX, isZ = false)
        } else {
            SlurlParser.DEFAULT_X.toFloat()
        }
        val resolvedY = if (sel != null) {
            MapScreenAccessibility.parseCoordinateOverride(coordYInput, sel.localY, isZ = false)
        } else {
            SlurlParser.DEFAULT_Y.toFloat()
        }
        val resolvedZ = if (sel != null) {
            MapScreenAccessibility.parseCoordinateOverride(coordZInput, defaultSelectedZ, isZ = true)
        } else {
            defaultSelectedZ
        }
        val headerTitle = sel?.regionName ?: (r.name ?: "—")

        ThemedSurface(
            role = ThemedSurfaceRole.PANEL,
            modifier = mod,
            shape = layout.topSheetShape(),
            containerColor = cs.surfaceContainerLow,
            borderColor = cs.outlineVariant,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = if (isCompactPortrait) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.rowVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(if (isCompactPortrait) 6.dp else 10.dp),
            ) {
                if (isCompactPortrait) {
                    MapInspectorPeekHandle(
                        headerTitle = headerTitle,
                        selectedTarget = sel,
                        region = r,
                        agentPositionFlow = host.session.agentPosition,
                        resolvedX = resolvedX,
                        resolvedY = resolvedY,
                        resolvedZ = resolvedZ,
                        isExpanded = isExpanded,
                        onExpandedChange = onExpandedChange,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(32.dp)
                            .height(4.dp)
                            .clip(layout.dragHandleShape())
                            .background(cs.outline.copy(alpha = 0.6f)),
                    )
                }

                if (!isCompactPortrait || isExpanded) {
                    if (!isConnected) {
                        SimulatorReconnectingBanner(testTag = "map_reconnecting_banner")
                    }

                    val scrollModifier = if (isCompactPortrait && expandedMaxHeight != Dp.Unspecified) {
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = expandedMaxHeight)
                            .verticalScroll(rememberScrollState())
                            .testTag("map_inspector_scroll")
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .testTag("map_inspector_scroll")
                    }
                    Column(
                        modifier = scrollModifier,
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        MapInspectorTeleportHeader(
                            host = host,
                            context = context,
                            uiState = uiState,
                            isConnected = isConnected,
                            disconnectedMsg = disconnectedMsg,
                            r = r,
                            mapBlocks = mapBlocks,
                            trackedFriend = trackedFriend,
                            scope = scope,
                            snack = snack,
                            clipboard = clipboard,
                            destination = destination,
                            onDestinationChange = onDestinationChange,
                            parsedDestination = parsedDestination,
                            parsedLocalCoordinates = parsedLocalCoordinates,
                            onJumpToCoordinates = onJumpToCoordinates,
                            triggerTeleport = triggerTeleport,
                            triggerRegionSearch = triggerRegionSearch,
                            sel = sel,
                            resolvedX = resolvedX,
                            resolvedY = resolvedY,
                            resolvedZ = resolvedZ,
                            headerTitle = headerTitle,
                            isCompactPortrait = isCompactPortrait,
                        )
                        MapInspectorSearchAndSelectionSection(
                            host = host,
                            context = context,
                            uiState = uiState,
                            isConnected = isConnected,
                            disconnectedMsg = disconnectedMsg,
                            scope = scope,
                            snack = snack,
                            selectSearchResult = selectSearchResult,
                            onDestinationChange = onDestinationChange,
                            sel = sel,
                            selIsSameRegion = selIsSameRegion,
                            defaultSelectedZ = defaultSelectedZ,
                            resolvedX = resolvedX,
                            resolvedY = resolvedY,
                            resolvedZ = resolvedZ,
                            showInlineSearchResults = !isCompactPortrait,
                            parsedLocalCoordinates = parsedLocalCoordinates,
                            coordinateJumpRegionName = sel?.regionName ?: r.name,
                            isSelectedRegionTarget = sel != null && !selIsSameRegion,
                            onJumpToCoordinates = onJumpToCoordinates,
                        )
                        MapInspectorTabsSection(
                            host = host,
                            context = context,
                            uiState = uiState,
                            isConnected = isConnected,
                            disconnectedMsg = disconnectedMsg,
                            r = r,
                            mapBlocks = mapBlocks,
                            mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
                            mapItems = mapItems,
                            inventoryState = inventoryState,
                            activeBeacon = activeBeacon,
                            scope = scope,
                            snack = snack,
                            clipboard = clipboard,
                            onDestinationChange = onDestinationChange,
                            minTileSizePx = minTileSizePx,
                            onWorldZoomLevelChange = onWorldZoomLevelChange,
                            activeInspectorTab = activeInspectorTab,
                            onActiveInspectorTabChange = onActiveInspectorTabChange,
                            landmarkUnresolvedMsg = landmarkUnresolvedMsg,
                            landmarkReadOnlyMsg = landmarkReadOnlyMsg,
                            displayLandmarks = displayLandmarks,
                            syncSelectedCoords = syncSelectedCoords,
                            activeMapItemTypes = activeMapItemTypes,
                            sel = sel,
                        )
                        MapInspectorQuickActionsSection(
                            host = host,
                            uiState = uiState,
                            isConnected = isConnected,
                            disconnectedMsg = disconnectedMsg,
                            r = r,
                            teleportHistory = teleportHistory,
                            scope = scope,
                            snack = snack,
                            onBookmarkNameInputChange = onBookmarkNameInputChange,
                            onBookmarkPinToFavoritesChange = onBookmarkPinToFavoritesChange,
                            showBookmarkButton = !isCompactPortrait,
                            showSnackbarHost = !isCompactPortrait,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun MapInspectorPeekHandle(
    headerTitle: String,
    selectedTarget: MapTapResult.OnlineRegion?,
    region: RegionInfo,
    agentPositionFlow: StateFlow<Vec3?>,
    resolvedX: Float,
    resolvedY: Float,
    resolvedZ: Float,
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val density = LocalDensity.current
    val dragThresholdPx = with(density) { 24.dp.toPx() }
    var dragDeltaPx by remember { mutableFloatStateOf(0f) }
    val sheetLabel = stringResource(R.string.world_map_tab_sim_info)
    val toggleCd = if (isExpanded) {
        stringResource(R.string.settings_panel_collapse_cd, sheetLabel)
    } else {
        stringResource(R.string.settings_panel_expand_cd, sheetLabel)
    }
    val stateLabel = if (isExpanded) {
        stringResource(R.string.a11y_state_expanded)
    } else {
        stringResource(R.string.a11y_state_collapsed)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = toggleCd
                stateDescription = stateLabel
            }
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta -> dragDeltaPx += delta },
                onDragStarted = { dragDeltaPx = 0f },
                onDragStopped = { velocity ->
                    when {
                        dragDeltaPx <= -dragThresholdPx || velocity < -400f -> onExpandedChange(true)
                        dragDeltaPx >= dragThresholdPx || velocity > 400f -> onExpandedChange(false)
                    }
                    dragDeltaPx = 0f
                },
            )
            .audioClickable(role = Role.Button) { onExpandedChange(!isExpanded) }
            .padding(vertical = LocalLinkpointDensity.current.microSpacing)
            .testTag("map_inspector_handle"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .size(width = 32.dp, height = 4.dp)
                .clip(layout.dragHandleShape())
                .background(cs.outline.copy(alpha = 0.6f)),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = headerTitle,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.linkpointHeading(),
                )
                MapInspectorSubtitle(
                    selectedTarget = selectedTarget,
                    region = region,
                    agentPositionFlow = agentPositionFlow,
                    resolvedX = resolvedX,
                    resolvedY = resolvedY,
                    resolvedZ = resolvedZ,
                )
            }
            Icon(
                imageVector = if (isExpanded) LinkpointIcons.Nav.ChevronDown else LinkpointIcons.Nav.ChevronUp,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun WorldMapCanvasPanel(
    host: ViewerHost,
    uiState: MapUiState,
    modifier: Modifier,
    r: RegionInfo,
    mapServerUrl: String?,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksLoading: Boolean,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    trackedFriend: TrackedFriendLocation?,
    defaultTileSizePx: Float,
    worldZoomLevel: Int,
    onWorldZoomLevelChange: (Int) -> Unit,
    onJumpGridXInputChange: (String) -> Unit,
    onJumpGridYInputChange: (String) -> Unit,
    tileSpan: Int,
    effectiveViewport: WorldMapViewport,
    applyWorldZoom: (Float) -> Unit,
    displayLandmarks: List<ResolvedLandmark>,
    visibleBounds: GridBounds,
    updateOverlayLayers: ((WorldMapOverlayLayers) -> WorldMapOverlayLayers) -> Unit,
    localTerrainTile: ImageBitmap?,
    latestMapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    latestRegion: RegionInfo,
    tierDefaults: DeviceTierDefaults,
    onDestinationChange: (String) -> Unit,
    onSelectTile: (MapTapResult) -> Unit,
    snack: SnackbarHostState,
    isCompactPortrait: Boolean = false,
    showFloatingSearch: Boolean = false,
    reservedBottomDp: Float = 0f,
    isConnected: Boolean = true,
    destination: String = "",
    parsedDestination: SlurlDestination? = null,
    parsedLocalCoordinates: LocalCoordinates? = null,
    onJumpToCoordinates: (LocalCoordinates) -> Unit = {},
    onUserSearchInputChange: (String) -> Unit = {},
    onTriggerRegionSearch: (String, Boolean, SlurlDestination?) -> Unit = { _, _, _ -> },
    onSelectSearchResult: (MapBlockInfo) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val mod = modifier
    with(uiState) {
        val latestViewport by rememberUpdatedState(effectiveViewport)
        val latestTileSpan by rememberUpdatedState(tileSpan)
        val latestApplyWorldZoom by rememberUpdatedState(applyWorldZoom)
        val activeAccountScope = remember(host.prefs.gridKey, host.session.selfName) { host.activeAccountKey() }
        val journalRevision by host.snapshotJournalStore.revision.collectAsStateWithLifecycle()
        val photoMemoryPins by produceState<List<WorldMapPhotoMemoryPin>>(
            initialValue = emptyList(),
            key1 = activeAccountScope,
            key2 = journalRevision,
        ) {
            value = withContext(Dispatchers.IO) {
                WorldMapPhotoMemoryLogic.groupByRegion(
                    host.snapshotJournalStore.loadGeoTaggedEntries(activeAccountScope),
                )
            }
        }
        var selectedPhotoMemoryPin by remember { mutableStateOf<WorldMapPhotoMemoryPin?>(null) }
        val latestPhotoMemoryPins by rememberUpdatedState(photoMemoryPins)
        val latestShowPhotoMemories by rememberUpdatedState(overlayLayers.showPhotoMemories)
        val latestPerformUiAudio by rememberUpdatedState(LocalUiAudioFeedback.current)
        val photoPinHitRadiusPx = with(LocalDensity.current) { 28.dp.toPx() }
        val mapClipboard = LocalClipboard.current
        val mapContext = LocalContext.current
        val mapScope = rememberCoroutineScope()
        val mapDisconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
        val accessibilityEnabled = remember(mapContext) {
            val am = mapContext.getSystemService(AccessibilityManager::class.java)
            am != null && (am.isEnabled || am.isTouchExplorationEnabled)
        }
        val inputModeManager = LocalInputModeManager.current
        var canvasHasKeyboardFocus by remember { mutableStateOf(false) }
        var canvasDirectlyFocused by remember { mutableStateOf(false) }
        var mapNavigationActive by remember { mutableStateOf(false) }
        val showDirectionalPanBar = MapScreenAccessibility.shouldShowDirectionalPanBar(
            accessibilityEnabled = accessibilityEnabled,
            keyboardNavigationActive = inputModeManager.inputMode == InputMode.Keyboard || canvasHasKeyboardFocus,
            panPadToggleEnabled = showPanPad,
        )
        val currentRegionLabel = r.name?.trim()?.takeIf { it.isNotEmpty() } ?: "${r.gridX}, ${r.gridY}"
        val zoomPercent = MapScreenAccessibility.formatWorldMapZoomPercent(effectiveViewport.tileSizePx)
        val worldMapCanvasCd = stringResource(R.string.world_map_canvas_cd)
        val baseCanvasState = stringResource(
            R.string.world_map_canvas_state,
            currentRegionLabel,
            zoomPercent,
        )
        val worldMapCanvasState = if (mapNavigationActive) {
            stringResource(R.string.world_map_navigation_mode_active_state, baseCanvasState)
        } else {
            baseCanvasState
        }
        val panNorthLabel = stringResource(R.string.world_map_action_pan_north)
        val panSouthLabel = stringResource(R.string.world_map_action_pan_south)
        val panEastLabel = stringResource(R.string.world_map_action_pan_east)
        val panWestLabel = stringResource(R.string.world_map_action_pan_west)
        val zoomInLabel = stringResource(R.string.world_map_action_zoom_in)
        val zoomOutLabel = stringResource(R.string.world_map_action_zoom_out)
        val recenterLabel = stringResource(R.string.world_map_action_recenter)
        val mapCanvasSemantics = MapScreenAccessibility.buildWorldMapCanvasSemantics(
            canvasDescription = worldMapCanvasCd,
            canvasState = worldMapCanvasState,
            panNorthLabel = panNorthLabel,
            panSouthLabel = panSouthLabel,
            panEastLabel = panEastLabel,
            panWestLabel = panWestLabel,
            zoomInLabel = zoomInLabel,
            zoomOutLabel = zoomOutLabel,
            recenterLabel = recenterLabel,
            onPanNorth = { viewport = viewport.panByRegions(0f, tileSpan.toFloat()) },
            onPanSouth = { viewport = viewport.panByRegions(0f, -tileSpan.toFloat()) },
            onPanEast = { viewport = viewport.panByRegions(tileSpan.toFloat(), 0f) },
            onPanWest = { viewport = viewport.panByRegions(-tileSpan.toFloat(), 0f) },
            onZoomIn = { applyWorldZoom(1.25f) },
            onZoomOut = { applyWorldZoom(0.8f) },
            onRecenter = {
                onWorldZoomLevelChange(1)
                viewport = WorldMapViewport(
                    centerGridX = r.gridX + 0.5f,
                    centerGridY = r.gridY + 0.5f,
                    tileSizePx = defaultTileSizePx,
                )
                selectedTarget = null
            },
        )
        val mapLook = LocalLinkpointLook.current
        val isPipBoyMap = LocalLinkpointLayout.current.navChrome == NavChrome.PIP_BOY
        val pipBoyMapAccent = if (isPipBoyMap) {
            resolvePipBoyTacticalAccentColor(accentColor = cs.primary, surfaceBackground = cs.background)
        } else {
            cs.primary
        }
        val chromeModifier = if (isCompactPortrait) {
            Modifier.pipBoyTacticalPanelFrame(enabled = isPipBoyMap, color = pipBoyMapAccent)
        } else {
            Modifier
                .clip(mapLook.tileShape)
                .themedBorder(color = if (isPipBoyMap) pipBoyMapAccent else cs.outlineVariant, shape = mapLook.tileShape)
                .pipBoyTacticalPanelFrame(enabled = isPipBoyMap, color = pipBoyMapAccent)
        }

        BoxWithConstraints(
            modifier = mod
                .then(chromeModifier)
                .background(pipBoyMapBackdropColor(isPipBoy = isPipBoyMap, background = cs.background))
                .clipToBounds()
                .onFocusChanged { focusState ->
                    canvasHasKeyboardFocus = focusState.hasFocus
                    canvasDirectlyFocused = focusState.isFocused
                }
                .linkpointDpadCapture(
                    baseStateDescription = worldMapCanvasState,
                    captureEnabled = canvasDirectlyFocused,
                    onCaptureChanged = { mapNavigationActive = it },
                    onCapturedKeyEvent = { event ->
                        MapScreenAccessibility.handleWorldMapKeyEvent(
                            key = event.key,
                            type = event.type,
                            onPanNorth = { viewport = viewport.panByRegions(0f, latestTileSpan.toFloat()) },
                            onPanSouth = { viewport = viewport.panByRegions(0f, -latestTileSpan.toFloat()) },
                            onPanEast = { viewport = viewport.panByRegions(latestTileSpan.toFloat(), 0f) },
                            onPanWest = { viewport = viewport.panByRegions(-latestTileSpan.toFloat(), 0f) },
                            onZoomIn = { latestApplyWorldZoom(1.25f) },
                            onZoomOut = { latestApplyWorldZoom(0.8f) },
                            onSelectCenter = {
                                val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                                val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                                val currentEffectiveViewport = if (latestTileSpan == 1) {
                                    viewport
                                } else {
                                    viewport.copy(tileSizePx = viewport.tileSizePx / latestTileSpan.toFloat())
                                }
                                selectWorldMapPoint(
                                    xPx = w / 2f,
                                    yPx = h / 2f,
                                    widthPx = w,
                                    heightPx = h,
                                    showPhotoMemories = latestShowPhotoMemories,
                                    viewport = currentEffectiveViewport,
                                    photoMemoryPins = latestPhotoMemoryPins,
                                    photoPinHitRadiusPx = photoPinHitRadiusPx,
                                    blocks = latestMapBlocks,
                                    currentRegion = latestRegion,
                                    onSelectPhotoPin = { selectedPhotoMemoryPin = it },
                                    onSelectTile = onSelectTile,
                                )
                            },
                        )
                    },
                )
                .semantics(properties = mapCanvasSemantics)
                .testTag("world_map_canvas")
                .onSizeChanged { canvasSize = it }
                .pointerInput(r.handle) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val span = latestTileSpan.toFloat()
                        viewport = viewport.panByPixels(pan.x * span, pan.y * span)
                        if (zoom != 1f) {
                            latestApplyWorldZoom(zoom)
                        }
                    }
                }
                .pointerInput(r.handle) {
                    detectTapGestures { offset ->
                        selectWorldMapPoint(
                            xPx = offset.x,
                            yPx = offset.y,
                            widthPx = size.width.toFloat(),
                            heightPx = size.height.toFloat(),
                            showPhotoMemories = latestShowPhotoMemories,
                            viewport = latestViewport,
                            photoMemoryPins = latestPhotoMemoryPins,
                            photoPinHitRadiusPx = photoPinHitRadiusPx,
                            blocks = latestMapBlocks,
                            currentRegion = latestRegion,
                            onSelectPhotoPin = {
                                latestPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                                selectedPhotoMemoryPin = it
                            },
                            onSelectTile = {
                                latestPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                                onSelectTile(it)
                            },
                        )
                    }
                },
        ) {
            val visibleTileOutcomes = remember(mapServerUrl, worldZoomLevel) {
                mutableStateMapOf<String, VisibleTileOutcome>()
            }
            val onTileLoadStateChange: (String, MapTileLoadState, Boolean) -> Unit = remember(visibleTileOutcomes) {
                { tileUrl, state, isOnlineRegion ->
                    visibleTileOutcomes[tileUrl] = VisibleTileOutcome(
                        state = state,
                        isOnlineRegion = isOnlineRegion,
                    )
                }
            }
            val onTileDisposed: (String) -> Unit = remember(visibleTileOutcomes) {
                { tileUrl ->
                    val _ = visibleTileOutcomes.remove(tileUrl)
                }
            }
            val tileStatus by remember(visibleTileOutcomes) {
                derivedStateOf { resolveWorldMapTileStatus(visibleTileOutcomes.values) }
            }

            // 1. Static/viewport-keyed tile layer isolated from live movement and radar emissions
            WorldMapTileLayer(
                viewport = effectiveViewport,
                canvasSize = canvasSize,
                region = r,
                mapBlocks = mapBlocks,
                mapServerUrl = mapServerUrl,
                localTerrainTile = localTerrainTile,
                mapTileLoader = host.mapTileLoader,
                onSelectTile = onSelectTile,
                worldZoomLevel = worldZoomLevel,
                tileSpan = tileSpan,
                displayTileSizePx = viewport.tileSizePx,
                maxHalfSpan = tierDefaults.worldMapRenderHalfSpan,
                onTileLoadStateChange = onTileLoadStateChange,
                onTileDisposed = onTileDisposed,
            )

            // 1.5. Optional Pip-Boy phosphor terrain scrim (sibling of WorldMapTileLayer to preserve isolation)
            PipBoyMapTerrainScrimOverlay(
                isPipBoy = isPipBoyMap,
                background = cs.background,
                isLight = LocalLinkpoint.current.isLight,
                testTagValue = "world_map_pipboy_scrim",
            )

            // 2. Live avatar radar dots, remote MapItem markers, YOU reticle, tracked friend beacon, and YOU badge
            WorldMapLiveOverlay(
                viewport = effectiveViewport,
                canvasSize = canvasSize,
                region = r,
                trackedFriend = trackedFriend,
                agentPositionFlow = host.session.agentPosition,
                nearbyFlow = host.session.nearby,
                mapItems = mapItems,
                displayTileSizePx = viewport.tileSizePx,
                overlayLayers = overlayLayers,
                photoMemoryPins = photoMemoryPins,
                onSelectPhotoMemoryPin = { selectedPhotoMemoryPin = it },
            )

            // Live Friend Beacon Pin when a friend has been located via FindAgent
            trackedFriend?.takeIf { it.status == TrackedFriendLocation.Status.LOCATED }?.let { friendLoc ->
                val beaconPt = effectiveViewport.gridToScreen(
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
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = mapLook.chipShape,
                        containerColor = cs.tertiaryContainer,
                        contentColor = cs.onTertiaryContainer,
                        borderColor = cs.tertiary,
                    ) {
                        Text(
                            text = friendLoc.friendName?.takeIf { it.isNotBlank() } ?: "—",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                        )
                    }
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = mapLook.badgeShape,
                        containerColor = cs.tertiaryContainer,
                        contentColor = cs.onTertiaryContainer,
                        borderColor = cs.tertiary,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = LinkpointIcons.Avatar.ResidentRound,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // Interactive Landmark Pins for resolved user landmarks in the visible viewport
            val visibleLandmarks = remember(displayLandmarks, visibleBounds) {
                WorldMapLandmarksLogic.visibleLandmarkPins(displayLandmarks, visibleBounds)
            }
            for (lm in visibleLandmarks) {
                val lmGridX = lm.gridX ?: continue
                val lmGridY = lm.gridY ?: continue
                val lmPt = effectiveViewport.gridToScreen(
                    lmGridX + (lm.localX / 256f).coerceIn(0f, 1f),
                    lmGridY + (lm.localY / 256f).coerceIn(0f, 1f),
                    canvasSize.width.toFloat().coerceAtLeast(1f),
                    canvasSize.height.toFloat().coerceAtLeast(1f),
                )
                val lmFallbackRegionName = stringResource(R.string.world_map_region_coords_fallback, lmGridX, lmGridY)
                ThemedClickableSurface(
                    onClick = {
                        val blk = mapBlocks[lmGridX to lmGridY]
                        val regionName = lm.regionName?.takeIf { it.isNotBlank() }
                            ?: blk?.name?.takeIf { it.isNotBlank() }
                            ?: lmFallbackRegionName
                        val handle = lm.regionHandle ?: MapTiles.regionHandle(lmGridX, lmGridY)
                        selectedTarget = MapTapResult.OnlineRegion(
                            gridX = lmGridX,
                            gridY = lmGridY,
                            localX = lm.localX,
                            localY = lm.localY,
                            regionName = regionName,
                            access = blk?.access,
                            regionHandle = handle,
                        )
                        onDestinationChange("$regionName/${lm.localX.toInt()}/${lm.localY.toInt()}/${lm.localZ.toInt()}")
                    },
                    shape = mapLook.badgeShape,
                    color = if (lm.isFavorite) cs.tertiaryContainer else cs.secondaryContainer,
                    contentColor = if (lm.isFavorite) cs.onTertiaryContainer else cs.onSecondaryContainer,
                    borderColor = if (lm.isFavorite) cs.tertiary else cs.secondary,
                    modifier = Modifier
                        .offset { IntOffset((lmPt.x - 14f).roundToInt(), (lmPt.y - 14f).roundToInt()) }
                        .size(28.dp)
                        .testTag("map_landmark_pin_${lm.itemId}"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (lm.isFavorite) LinkpointIcons.Action.Favorite else Icons.Filled.Place,
                            contentDescription = lm.name,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            // Highlighted Destination Pin when an online region is tapped
            selectedTarget?.let { target ->
                val pinPt = effectiveViewport.gridToScreen(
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
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = mapLook.chipShape,
                        containerColor = cs.surfaceContainerHigh,
                        borderColor = cs.primary,
                    ) {
                        Text(
                            text = target.regionName,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                        )
                    }
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = mapLook.badgeShape,
                        containerColor = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = LinkpointIcons.World.LandmarkPin,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            val resolvedZoomStackLayout = MapScreenAccessibility.resolveZoomStackLayout(
                availableCanvasHeightDp = maxHeight.value,
                reservedBottomDp = reservedBottomDp,
            )
            val zoomStackLayout = when {
                resolvedZoomStackLayout == MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 &&
                    maxWidth < 224.dp -> MapScreenAccessibility.MapZoomStackLayout.VERTICAL

                resolvedZoomStackLayout == MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 &&
                    maxWidth < 300.dp -> MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL

                else -> resolvedZoomStackLayout
            }
            val floatingSearchEndInset = when (zoomStackLayout) {
                MapScreenAccessibility.MapZoomStackLayout.VERTICAL -> 64.dp
                MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 -> 112.dp
                MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL -> 8.dp
            }
            val floatingSearchTopInset = when (zoomStackLayout) {
                MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL -> 62.dp
                else -> 8.dp
            }
            val placeFloatingSearchAndHudSideBySide =
                maxHeight < 220.dp && (maxWidth - 8.dp - floatingSearchEndInset) >= 340.dp

            // 2.5. Floating Top-Left Search Overlay (compact portrait) + Grid Coordinate HUD
            val gridHudChip: @Composable (Modifier) -> Unit = { chipModifier ->
                ThemedSurface(
                    modifier = chipModifier.testTag("map_grid_hud"),
                    role = ThemedSurfaceRole.CARD,
                    shape = mapLook.cardShape,
                    containerColor = cs.hudOverlaySurface(mapLook),
                    borderColor = cs.outlineVariant,
                ) {
                    FlowRow(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .minimumInteractiveComponentSize()
                                .audioClickable(role = Role.Button) {
                                    onJumpGridXInputChange(floor(viewport.centerGridX).toInt().toString())
                                    onJumpGridYInputChange(floor(viewport.centerGridY).toInt().toString())
                                    showJumpGridDialog = true
                                }
                                .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = LocalLinkpointDensity.current.compactSpacing)
                                .testTag("map_jump_grid_button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.world_map_hud_coords,
                                    floor(viewport.centerGridX).toInt(),
                                    floor(viewport.centerGridY).toInt(),
                                    worldZoomLevel,
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (mapBlocksLoading) {
                            CrystalLoader(
                                size = 24.dp,
                                variant = CrystalLoaderVariant.Inline,
                                bounded = false,
                            )
                        } else {
                            ThemedIconButton(
                                onClick = {
                                    val _ = host.session.requestMapBlocksForViewport(
                                        minX = visibleBounds.minX,
                                        maxX = visibleBounds.maxX,
                                        minY = visibleBounds.minY,
                                        maxY = visibleBounds.maxY,
                                        centerX = viewport.centerGridX,
                                        centerY = viewport.centerGridY,
                                        forceRefresh = true,
                                    )
                                },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("map_refresh_blocks_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Refresh,
                                    contentDescription = stringResource(R.string.world_map_refresh),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        ThemedIconButton(
                            onClick = { showPanPad = !showPanPad },
                            checked = showPanPad,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("map_pan_pad_toggle"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.MoveObject,
                                contentDescription = stringResource(R.string.enum_movement_control_style_dpad),
                                tint = if (showPanPad) cs.primary else cs.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            if (isCompactPortrait && showFloatingSearch) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .padding(
                            top = floatingSearchTopInset,
                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            end = floatingSearchEndInset,
                        ),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    if (placeFloatingSearchAndHudSideBySide) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            WorldMapFloatingSearchBar(
                                destination = destination,
                                onDestinationChange = onUserSearchInputChange,
                                parsedDestination = parsedDestination,
                                parsedLocalCoordinates = parsedLocalCoordinates,
                                isConnected = isConnected,
                                isSearching = isSearching,
                                onFind = {
                                    if (parsedLocalCoordinates != null) {
                                        onJumpToCoordinates(parsedLocalCoordinates)
                                    } else {
                                        onTriggerRegionSearch(destination, false, null)
                                    }
                                },
                                onImeSearch = {
                                    if (parsedLocalCoordinates != null) {
                                        onJumpToCoordinates(parsedLocalCoordinates)
                                    } else {
                                        val query = parsedDestination?.region?.takeIf { it.isNotBlank() } ?: destination
                                        onTriggerRegionSearch(query, true, parsedDestination)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                inputModifier = Modifier.worldTextInputFocus(host.worldInput),
                            )
                            gridHudChip(Modifier)
                        }
                    } else {
                        WorldMapFloatingSearchBar(
                            destination = destination,
                            onDestinationChange = onUserSearchInputChange,
                            parsedDestination = parsedDestination,
                            parsedLocalCoordinates = parsedLocalCoordinates,
                            isConnected = isConnected,
                            isSearching = isSearching,
                            onFind = {
                                if (parsedLocalCoordinates != null) {
                                    onJumpToCoordinates(parsedLocalCoordinates)
                                } else {
                                    onTriggerRegionSearch(destination, false, null)
                                }
                            },
                            onImeSearch = {
                                if (parsedLocalCoordinates != null) {
                                    onJumpToCoordinates(parsedLocalCoordinates)
                                } else {
                                    val query = parsedDestination?.region?.takeIf { it.isNotBlank() } ?: destination
                                    onTriggerRegionSearch(query, true, parsedDestination)
                                }
                            },
                            inputModifier = Modifier.worldTextInputFocus(host.worldInput),
                        )
                        gridHudChip(Modifier)
                    }
                    WorldMapTileStatusPill(
                        status = tileStatus,
                        zoomLevel = worldZoomLevel,
                    )
                    val sel = selectedTarget
                    WorldMapFloatingSearchResultsOverlay(
                        isSearching = isSearching,
                        searchError = searchError,
                        searchResults = searchResults,
                        lastSearchQuery = lastSearchQuery,
                        selectedTarget = sel,
                        onSelectResult = onSelectSearchResult,
                        parsedLocalCoordinates = parsedLocalCoordinates,
                        coordinateJumpRegionName = sel?.regionName ?: r.name,
                        isSelectedRegionTarget = sel != null && (sel.gridX != r.gridX || sel.gridY != r.gridY),
                        onJumpToCoordinates = onJumpToCoordinates,
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(LocalLinkpointDensity.current.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    horizontalAlignment = Alignment.Start,
                ) {
                    gridHudChip(Modifier)
                    WorldMapTileStatusPill(
                        status = tileStatus,
                        zoomLevel = worldZoomLevel,
                    )
                }
            }

            // 3. Adaptive Top-Right Zoom, Recenter & Layers Pill (48.dp touch targets)
            WorldMapAdaptiveZoomStack(
                layout = zoomStackLayout,
                showLegendSheet = showLegendSheet,
                onZoomIn = { applyWorldZoom(1.25f) },
                onZoomOut = { applyWorldZoom(0.8f) },
                onRecenter = {
                    onWorldZoomLevelChange(1)
                    viewport = WorldMapViewport(
                        centerGridX = r.gridX + 0.5f,
                        centerGridY = r.gridY + 0.5f,
                        tileSizePx = defaultTileSizePx,
                    )
                    selectedTarget = null
                },
                onToggleLegend = { showLegendSheet = true },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (isCompactPortrait) LocalLinkpointDensity.current.menuItemVerticalPadding else LocalLinkpointDensity.current.listSpacing),
            )

            if (showLegendSheet) {
                WorldMapLegendSheet(
                    layers = overlayLayers,
                    onUpdateLayers = updateOverlayLayers,
                    onReset = { updateOverlayLayers { WorldMapOverlayLayers.DEFAULT } },
                    onDismiss = { showLegendSheet = false },
                )
            }
            selectedPhotoMemoryPin?.let { pin ->
                WorldMapPhotoMemorySheet(
                    pin = pin,
                    accountScope = activeAccountScope,
                    journalStore = host.snapshotJournalStore,
                    onTeleport = { entry ->
                        dispatchPhotoMemoryTeleport(
                            session = host.session,
                            pin = pin,
                            entry = entry,
                            disconnectedMessage = mapDisconnectedMsg,
                            rejectedMessage = mapContext.getString(R.string.world_map_photo_memory_teleport_rejected),
                            scope = mapScope,
                            snack = snack,
                            onTeleportStarted = { selectedPhotoMemoryPin = null },
                        )
                    },
                    onCopySlurl = { slurl ->
                        copyPhotoMemorySlurl(
                            slurl = slurl,
                            clipLabel = mapContext.getString(R.string.world_map_photo_memory_slurl_label),
                            copiedMessage = mapContext.getString(R.string.world_map_copied_slurl, slurl),
                            clipboard = mapClipboard,
                            scope = mapScope,
                            snack = snack,
                        )
                    },
                    onRemoveEntry = { entry ->
                        mapScope.launch {
                            val _ = withContext(Dispatchers.IO) {
                                host.snapshotJournalStore.removeEntry(activeAccountScope, entry.id)
                            }
                            val remaining = pin.entries.filterNot { it.id == entry.id }
                            selectedPhotoMemoryPin = if (remaining.isEmpty()) null else pin.copy(entries = remaining)
                        }
                    },
                    onDismiss = { selectedPhotoMemoryPin = null },
                )
            }

            // 4. Accessible Directional Pan Step Controls (shown only for TalkBack, keyboard, or pan-pad toggle)
            if (showDirectionalPanBar) {
                WorldMapDirectionalPanBar(
                    onPanWest = { viewport = viewport.panByRegions(-tileSpan.toFloat(), 0f) },
                    onPanNorth = { viewport = viewport.panByRegions(0f, tileSpan.toFloat()) },
                    onPanSouth = { viewport = viewport.panByRegions(0f, -tileSpan.toFloat()) },
                    onPanEast = { viewport = viewport.panByRegions(tileSpan.toFloat(), 0f) },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(
                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            end = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            top = LocalLinkpointDensity.current.menuItemVerticalPadding,
                            bottom = if (reservedBottomDp > 0f) (reservedBottomDp + 8f).dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                        ),
                )
            }

            if (mapNavigationActive) {
                WorldMapReticleOverlay(modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}

internal fun selectWorldMapPoint(
    xPx: Float,
    yPx: Float,
    widthPx: Float,
    heightPx: Float,
    showPhotoMemories: Boolean,
    viewport: WorldMapViewport,
    photoMemoryPins: List<WorldMapPhotoMemoryPin>,
    photoPinHitRadiusPx: Float,
    blocks: Map<Pair<Int, Int>, MapBlockInfo>,
    currentRegion: RegionInfo,
    onSelectPhotoPin: (WorldMapPhotoMemoryPin) -> Unit,
    onSelectTile: (MapTapResult) -> Unit,
) {
    if (showPhotoMemories) {
        val hitPin = WorldMapPhotoMemoryLogic.hitTestPin(
            tapX = xPx,
            tapY = yPx,
            widthPx = widthPx,
            heightPx = heightPx,
            viewport = viewport,
            pins = photoMemoryPins,
            hitRadiusPx = photoPinHitRadiusPx,
        )
        if (hitPin != null) {
            onSelectPhotoPin(hitPin)
            return
        }
    }
    val hit = viewport.resolveTap(
        tapX = xPx,
        tapY = yPx,
        widthPx = widthPx,
        heightPx = heightPx,
        blocks = blocks,
        currentGridX = currentRegion.gridX,
        currentGridY = currentRegion.gridY,
        currentRegionName = currentRegion.name,
        currentAccess = currentRegion.access,
    )
    onSelectTile(hit)
}

@Composable
internal fun WorldMapReticleOverlay(
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val reticleCd = stringResource(R.string.world_map_reticle_cd)
    Canvas(
        modifier = modifier
            .size(44.dp)
            .semantics { contentDescription = reticleCd }
            .testTag("world_map_reticle"),
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val outerRadius = size.minDimension * 0.32f
        val armStart = outerRadius + 3.dp.toPx()
        val armEnd = size.minDimension * 0.48f
        val haloColor = cs.scrim.copy(alpha = 0.72f)
        val reticleColor = cs.primary
        val haloStroke = 4.dp.toPx()
        val lineStroke = 2.dp.toPx()

        drawCircle(
            color = haloColor,
            radius = outerRadius,
            center = Offset(cx, cy),
            style = Stroke(width = haloStroke),
        )
        drawCircle(
            color = reticleColor,
            radius = outerRadius,
            center = Offset(cx, cy),
            style = Stroke(width = lineStroke),
        )

        val arms = listOf(
            Offset(cx, cy - armEnd) to Offset(cx, cy - armStart),
            Offset(cx, cy + armStart) to Offset(cx, cy + armEnd),
            Offset(cx - armEnd, cy) to Offset(cx - armStart, cy),
            Offset(cx + armStart, cy) to Offset(cx + armEnd, cy),
        )
        for ((start, end) in arms) {
            drawLine(
                color = haloColor,
                start = start,
                end = end,
                strokeWidth = haloStroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = reticleColor,
                start = start,
                end = end,
                strokeWidth = lineStroke,
                cap = StrokeCap.Round,
            )
        }
        drawCircle(color = haloColor, radius = 3.dp.toPx(), center = Offset(cx, cy))
        drawCircle(color = reticleColor, radius = 1.8.dp.toPx(), center = Offset(cx, cy))
    }
}

@Composable
internal fun WorldMapFloatingSearchBar(
    destination: String,
    onDestinationChange: (String) -> Unit,
    parsedDestination: SlurlDestination?,
    isConnected: Boolean,
    isSearching: Boolean,
    onFind: () -> Unit,
    onImeSearch: () -> Unit,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
    parsedLocalCoordinates: LocalCoordinates? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val destinationError = if (
        destination.isNotBlank() &&
        parsedDestination == null &&
        parsedLocalCoordinates == null
    ) {
        stringResource(R.string.world_map_destination_invalid)
    } else {
        null
    }
    val canInvokeFind = (isConnected || parsedLocalCoordinates != null) && destination.isNotBlank() && !isSearching
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.panelShape,
        containerColor = cs.hudOverlaySurface(look),
        borderColor = cs.outlineVariant,
        modifier = modifier
            .fillMaxWidth()
            .testTag("map_floating_search_bar"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            ThemedTextField(
                value = destination,
                onValueChange = onDestinationChange,
                modifier = Modifier
                    .weight(1f)
                    .then(inputModifier)
                    .linkpointFieldError(destinationError)
                    .testTag("map_destination_input"),
                accessibilityLabel = stringResource(R.string.world_map_teleport_to_region_or_slurl),
                placeholder = {
                    Text(
                        text = stringResource(R.string.world_map_teleport_to_region_or_slurl),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                isError = destinationError != null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (destination.isNotBlank()) onImeSearch()
                    },
                ),
                singleLine = true,
            )
            ThemedIconButton(
                enabled = canInvokeFind,
                onClick = onFind,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_find_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Search,
                    contentDescription = stringResource(R.string.world_map_find),
                    tint = if (canInvokeFind) {
                        cs.primary
                    } else {
                        cs.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
internal fun WorldMapFloatingSearchResultsOverlay(
    isSearching: Boolean,
    searchError: String?,
    searchResults: List<MapBlockInfo>,
    lastSearchQuery: String?,
    selectedTarget: MapTapResult.OnlineRegion?,
    onSelectResult: (MapBlockInfo) -> Unit,
    modifier: Modifier = Modifier,
    parsedLocalCoordinates: LocalCoordinates? = null,
    coordinateJumpRegionName: String? = null,
    isSelectedRegionTarget: Boolean = false,
    onJumpToCoordinates: (LocalCoordinates) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    when {
        parsedLocalCoordinates != null || searchResults.isNotEmpty() -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                borderColor = cs.outlineVariant,
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("map_search_results_list"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState())
                        .selectableGroup(),
                ) {
                    if (parsedLocalCoordinates != null) {
                        MapCoordinateJumpSuggestionRow(
                            coordinates = parsedLocalCoordinates,
                            regionName = coordinateJumpRegionName,
                            isSelectedRegion = isSelectedRegionTarget,
                            showDivider = searchResults.isNotEmpty(),
                            onClick = { onJumpToCoordinates(parsedLocalCoordinates) },
                        )
                    }
                    searchResults.forEachIndexed { idx, block ->
                        val isSelected = selectedTarget != null &&
                            selectedTarget.gridX == block.x &&
                            selectedTarget.gridY == block.y
                        MapSearchResultRow(
                            block = block,
                            isSelected = isSelected,
                            minHeight = 48.dp,
                            trailingSpacing = 8.dp,
                            showDivider = idx < searchResults.lastIndex,
                            onClick = { onSelectResult(block) },
                        )
                    }
                }
            }
        }

        isSearching -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                borderColor = cs.outlineVariant,
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("map_search_loading"),
            ) {
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    SkeletonCardList(
                        count = 2,
                        contentDescription = stringResource(R.string.world_map_searching_regions),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(R.string.world_map_searching_regions),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }

        searchError != null -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                borderColor = cs.error,
                modifier = modifier.fillMaxWidth(),
            ) {
                ThemedInlineStatusText(
                    text = searchError,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.error,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("map_search_error"),
                )
            }
        }

        lastSearchQuery != null -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                borderColor = cs.outlineVariant,
                modifier = modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.world_map_no_regions_found, lastSearchQuery),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("map_search_no_results"),
                )
            }
        }
    }
}

@Composable
internal fun WorldMapAdaptiveZoomStack(
    layout: MapScreenAccessibility.MapZoomStackLayout,
    showLegendSheet: Boolean,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onRecenter: () -> Unit,
    onToggleLegend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val zoomInButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onZoomIn,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_zoom_in"),
        ) {
            Icon(LinkpointIcons.Action.Add, contentDescription = stringResource(R.string.world_map_action_zoom_in))
        }
    }
    val zoomOutButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onZoomOut,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_zoom_out"),
        ) {
            Icon(LinkpointIcons.Action.Decrease, contentDescription = stringResource(R.string.world_map_action_zoom_out))
        }
    }
    val recenterButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onRecenter,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_recenter"),
        ) {
            Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = stringResource(R.string.world_map_recenter_cd), tint = cs.primary)
        }
    }
    val legendButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onToggleLegend,
            checked = showLegendSheet,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_legend_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Layout.Layers,
                contentDescription = stringResource(R.string.world_map_legend_button_cd),
                tint = if (showLegendSheet) cs.primary else cs.onSurface,
            )
        }
    }

    val look = LocalLinkpointLook.current
    ThemedSurface(
        modifier = modifier.testTag("map_zoom_stack"),
        role = ThemedSurfaceRole.CARD,
        shape = look.panelShape,
        containerColor = cs.hudOverlaySurface(look),
        borderColor = cs.outlineVariant,
    ) {
        when (layout) {
            MapScreenAccessibility.MapZoomStackLayout.VERTICAL -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    zoomInButton()
                    ThemedHorizontalDivider(modifier = Modifier.width(36.dp))
                    zoomOutButton()
                    ThemedHorizontalDivider(modifier = Modifier.width(36.dp))
                    recenterButton()
                    ThemedHorizontalDivider(modifier = Modifier.width(36.dp))
                    legendButton()
                }
            }

            MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        zoomInButton()
                        zoomOutButton()
                    }
                    ThemedHorizontalDivider(modifier = Modifier.width(84.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        recenterButton()
                        legendButton()
                    }
                }
            }

            MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    zoomInButton()
                    zoomOutButton()
                    recenterButton()
                    legendButton()
                }
            }
        }
    }
}

@Composable
internal fun WorldMapDirectionalPanBar(
    onPanWest: () -> Unit,
    onPanNorth: () -> Unit,
    onPanSouth: () -> Unit,
    onPanEast: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        modifier = modifier.testTag("map_pan_bar"),
        shape = look.tileShape,
        containerColor = cs.hudOverlaySurface(look),
        borderColor = cs.outlineVariant,
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.Center,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedIconButton(
                onClick = onPanWest,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_west"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronLeft, contentDescription = stringResource(R.string.world_map_pan_west_cd))
            }
            ThemedIconButton(
                onClick = onPanNorth,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_north"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronUp, contentDescription = stringResource(R.string.world_map_pan_north_cd))
            }
            ThemedIconButton(
                onClick = onPanSouth,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_south"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronDown, contentDescription = stringResource(R.string.world_map_pan_south_cd))
            }
            ThemedIconButton(
                onClick = onPanEast,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_east"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronRight, contentDescription = stringResource(R.string.world_map_pan_east_cd))
            }
        }
    }
}

private val MAP_DESTINATION_BAR_SINGLE_ROW_MIN_WIDTH = 420.dp
private const val MAP_DESTINATION_BAR_STACK_FONT_SCALE = 1.3f

internal fun shouldStackMapDestinationBar(
    maxWidth: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = maxWidth < MAP_DESTINATION_BAR_SINGLE_ROW_MIN_WIDTH ||
    effectiveFontScale(fontScale, largeTypeEnabled) >= MAP_DESTINATION_BAR_STACK_FONT_SCALE

@Composable
internal fun MapDestinationBar(
    destination: String,
    onDestinationChange: (String) -> Unit,
    parsedDestination: SlurlDestination?,
    destinationError: String?,
    isConnected: Boolean,
    isSearching: Boolean,
    onCopySlurl: () -> Unit,
    onFind: () -> Unit,
    onTeleport: () -> Unit,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
    parsedLocalCoordinates: LocalCoordinates? = null,
) {
    val fontScale = currentEffectiveFontScale()
    val destinationField: @Composable (Modifier) -> Unit = { fieldModifier ->
        ThemedTextField(
            value = destination,
            onValueChange = onDestinationChange,
            modifier = fieldModifier
                .then(inputModifier)
                .linkpointFieldError(destinationError)
                .testTag("map_destination_input"),
            label = { Text(stringResource(R.string.world_map_teleport_to_region_or_slurl)) },
            placeholder = { Text(stringResource(R.string.world_map_region_128_128_30_or)) },
            isError = destinationError != null,
            supportingText = if (destination.isNotBlank()) {
                {
                    Text(
                        text = parsedDestination?.let {
                            stringResource(R.string.world_map_destination_label, it.toDisplayLabel())
                        } ?: parsedLocalCoordinates?.let {
                            stringResource(R.string.world_map_jump_to_coordinates, it.x, it.y, it.z)
                        } ?: destinationError.orEmpty(),
                    )
                }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(
                onGo = { if (destination.isNotBlank()) onTeleport() },
            ),
            singleLine = true,
            trailingIcon = {
                ThemedIconButton(
                    onClick = onCopySlurl,
                    modifier = Modifier.testTag("map_copy_slurl"),
                ) {
                    Icon(
                        LinkpointIcons.Action.Copy,
                        contentDescription = stringResource(R.string.world_places_action_copy_slurl),
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
        )
    }
    val findButton: @Composable () -> Unit = {
        ThemedButton(
            enabled = (isConnected || parsedLocalCoordinates != null) && destination.isNotBlank() && !isSearching,
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("map_find_button"),
            onClick = onFind,
        ) { Text(stringResource(R.string.world_map_find)) }
    }
    val goButton: @Composable () -> Unit = {
        ThemedButton(
            enabled = isConnected && destination.isNotBlank(),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("map_teleport_button"),
            onClick = onTeleport,
        ) { Text(stringResource(R.string.world_map_go)) }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val stackActions = shouldStackMapDestinationBar(
            maxWidth = maxWidth,
            fontScale = fontScale,
        )
        if (stackActions) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                destinationField(Modifier.fillMaxWidth())
                ThemedFlowActionRow(
                    horizontalSpacing = 6.dp,
                    verticalSpacing = 6.dp,
                ) {
                    findButton()
                    goButton()
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                destinationField(Modifier.weight(1f))
                findButton()
                goButton()
            }
        }
    }
}

@Composable
private fun MapBookmarkDialog(
    host: ViewerHost,
    isConnected: Boolean,
    disconnectedMsg: String,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    bookmarkNameInput: String,
    onBookmarkNameInputChange: (String) -> Unit,
    bookmarkPinToFavorites: Boolean,
    onBookmarkPinToFavoritesChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    ThemedDialog(
        title = stringResource(R.string.world_map_bookmark_dialog_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("map_bookmark_dialog"),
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
                        onDismiss()
                        scope.launch {
                            snack.showSnackbar(
                                when {
                                    id == null -> context.getString(R.string.world_map_landmark_create_failed)
                                    pinned -> context.getString(R.string.world_map_landmark_saved_pinned)
                                    else -> context.getString(R.string.world_map_landmark_created_inventory)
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
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        ThemedTextField(
            value = bookmarkNameInput,
            onValueChange = { onBookmarkNameInputChange(it) },
            label = { Text(stringResource(R.string.world_map_bookmark_name_label)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("map_bookmark_name_input"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.world_map_bookmark_pin_to_favorites),
            checked = bookmarkPinToFavorites,
            onCheckedChange = { onBookmarkPinToFavoritesChange(it) },
            modifier = Modifier.testTag("map_bookmark_pin_switch"),
        )
    }
}

@Immutable
internal data class WorldMapTileSpec(
    val gx: Int,
    val gy: Int,
    val topLeftX: Int,
    val topLeftY: Int,
    val isCurrent: Boolean,
    val block: MapBlockInfo?,
    val isOnline: Boolean,
    val tileUrl: String?,
    val tileRegionName: String?,
    val resolvedAccess: Int?,
)

@Composable
internal fun WorldMapTileLayer(
    viewport: WorldMapViewport,
    canvasSize: IntSize,
    region: RegionInfo,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapServerUrl: String?,
    localTerrainTile: ImageBitmap?,
    onSelectTile: (MapTapResult) -> Unit,
    mapTileLoader: MapTileLoader? = null,
    worldZoomLevel: Int = 1,
    tileSpan: Int = 1,
    displayTileSizePx: Float = viewport.tileSizePx,
    maxHalfSpan: Int = WorldMapViewport.MAX_RENDER_HALF_SPAN,
    onComposed: (() -> Unit)? = null,
    tileSlot: (@Composable (WorldMapTileSpec) -> Unit)? = null,
    onTileLoadStateChange: ((String, MapTileLoadState, Boolean) -> Unit)? = null,
    onTileDisposed: ((String) -> Unit)? = null,
) {
    onComposed?.invoke()
    val cw = canvasSize.width.toFloat().coerceAtLeast(1f)
    val ch = canvasSize.height.toFloat().coerceAtLeast(1f)
    val safeTileSpan = tileSpan.coerceAtLeast(1)
    val safeMaxHalfSpan = maxHalfSpan.coerceAtLeast(1)
    val renderBounds = remember(viewport, cw, ch, safeTileSpan, safeMaxHalfSpan) {
        val visible = viewport.visibleGridBounds(widthPx = cw, heightPx = ch, paddingTiles = safeTileSpan)
        viewport.renderGridBounds(visible, maxHalfSpan = safeMaxHalfSpan * safeTileSpan)
    }
    val alignedStartX = (renderBounds.minX / safeTileSpan) * safeTileSpan
    val alignedEndX = (renderBounds.maxX / safeTileSpan) * safeTileSpan
    val alignedStartY = (renderBounds.minY / safeTileSpan) * safeTileSpan
    val alignedEndY = (renderBounds.maxY / safeTileSpan) * safeTileSpan

    if (tileSlot != null) {
        var gy = alignedStartY
        while (gy <= alignedEndY) {
            var gx = alignedStartX
            while (gx <= alignedEndX) {
                key(gx, gy) {
                    val topLeft = viewport.gridToScreen(gx.toFloat(), (gy + safeTileSpan).toFloat(), cw, ch)
                    val isCurrent = region.gridX in gx until (gx + safeTileSpan) &&
                        region.gridY in gy until (gy + safeTileSpan)
                    val block = if (safeTileSpan == 1) {
                        mapBlocks[gx to gy]
                    } else {
                        mapBlocks.values.firstOrNull {
                            it.x in gx until (gx + safeTileSpan) &&
                                it.y in gy until (gy + safeTileSpan) &&
                                MapTiles.isBlockOnline(it)
                        }
                    }
                    val isOnline = isCurrent || MapTiles.isBlockOnline(block)
                    val tileUrl = if (isOnline || worldZoomLevel > 1) {
                        MapTiles.tileUrl(gx, gy, mapServerUrl, zoomLevel = worldZoomLevel)
                    } else {
                        null
                    }
                    val tileRegionName = block?.name?.takeIf { it.isNotBlank() }
                        ?: if (isCurrent) region.name?.takeIf { it.isNotBlank() } else null
                    val resolvedAccess = block?.access ?: if (isCurrent) region.access else null
                    tileSlot(
                        WorldMapTileSpec(
                            gx = gx,
                            gy = gy,
                            topLeftX = topLeft.x.roundToInt(),
                            topLeftY = topLeft.y.roundToInt(),
                            isCurrent = isCurrent,
                            block = block,
                            isOnline = isOnline,
                            tileUrl = tileUrl,
                            tileRegionName = tileRegionName,
                            resolvedAccess = resolvedAccess,
                        ),
                    )
                }
                gx += safeTileSpan
            }
            gy += safeTileSpan
        }
        return
    }

    val density = LocalDensity.current
    val minTileSizePx = WorldMapViewport.minTileSizePxForDensity(density.density)
    val tileDp = with(density) { displayTileSizePx.coerceAtLeast(minTileSizePx).toDp() }
    val mapGridDescription =
        MapScreenAccessibility.localizedMapGridDescription(region.name, region.gridX, region.gridY)

    // mapGridSummarySemantics keeps TalkBack concise instead of clearing descendant tile semantics
    Box(
        modifier = Modifier
            .fillMaxSize()
            .mapGridSummarySemantics(mapGridDescription),
    ) {
        var gy = alignedStartY
        while (gy <= alignedEndY) {
            var gx = alignedStartX
            while (gx <= alignedEndX) {
                key(gx, gy) {
                    val topLeft = viewport.gridToScreen(gx.toFloat(), (gy + safeTileSpan).toFloat(), cw, ch)
                    val isCurrent = region.gridX in gx until (gx + safeTileSpan) &&
                        region.gridY in gy until (gy + safeTileSpan)
                    val block = if (safeTileSpan == 1) {
                        mapBlocks[gx to gy]
                    } else {
                        mapBlocks.values.firstOrNull {
                            it.x in gx until (gx + safeTileSpan) &&
                                it.y in gy until (gy + safeTileSpan) &&
                                MapTiles.isBlockOnline(it)
                        }
                    }
                    val isOnline = isCurrent || MapTiles.isBlockOnline(block)
                    val tileUrl = if (isOnline || worldZoomLevel > 1) {
                        MapTiles.tileUrl(gx, gy, mapServerUrl, zoomLevel = worldZoomLevel)
                    } else {
                        null
                    }
                    val tileRegionName = block?.name?.takeIf { it.isNotBlank() }
                        ?: if (isCurrent) region.name?.takeIf { it.isNotBlank() } else null
                    val resolvedAccess = block?.access ?: if (isCurrent) region.access else null
                    WorldMapTile(
                        spec = WorldMapTileSpec(
                            gx = gx,
                            gy = gy,
                            topLeftX = topLeft.x.roundToInt(),
                            topLeftY = topLeft.y.roundToInt(),
                            isCurrent = isCurrent,
                            block = block,
                            isOnline = isOnline,
                            tileUrl = tileUrl,
                            tileRegionName = tileRegionName,
                            resolvedAccess = resolvedAccess,
                        ),
                        tileDp = tileDp,
                        tileSizePx = displayTileSizePx,
                        regionHandle = region.handle,
                        regionGridX = region.gridX,
                        regionGridY = region.gridY,
                        worldZoomLevel = worldZoomLevel,
                        tileSpan = safeTileSpan,
                        localTerrainTile = if (isCurrent) localTerrainTile else null,
                        mapTileLoader = mapTileLoader,
                        onSelectTile = onSelectTile,
                        onTileLoadStateChange = onTileLoadStateChange,
                        onTileDisposed = onTileDisposed,
                    )
                }
                gx += safeTileSpan
            }
            gy += safeTileSpan
        }
    }
}

@Composable
internal fun WorldMapTile(
    spec: WorldMapTileSpec,
    tileDp: Dp,
    tileSizePx: Float,
    regionHandle: Long,
    regionGridX: Int,
    regionGridY: Int,
    worldZoomLevel: Int,
    tileSpan: Int,
    localTerrainTile: ImageBitmap?,
    onSelectTile: (MapTapResult) -> Unit,
    mapTileLoader: MapTileLoader? = null,
    onTileLoadStateChange: ((String, MapTileLoadState, Boolean) -> Unit)? = null,
    onTileDisposed: ((String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val mapPalette = remember(lp) { lp.mapCartographicPalette() }
    val gx = spec.gx
    val gy = spec.gy
    val isCurrent = spec.isCurrent
    val block = spec.block
    val isOnline = spec.isOnline
    val tileUrl = spec.tileUrl
    val tileRegionName = spec.tileRegionName
    val resolvedAccess = spec.resolvedAccess
    val tileDescription = MapScreenAccessibility.localizedTileContentDescription(
        regionName = tileRegionName,
        gridX = gx,
        gridY = gy,
        isCurrent = isCurrent,
        isOnline = isOnline,
    )
    val targetGx = block?.x ?: if (isCurrent) regionGridX else gx
    val targetGy = block?.y ?: if (isCurrent) regionGridY else gy
    val fallbackTileRegionName = stringResource(R.string.world_map_region_coords_fallback, targetGx, targetGy)
    val selectTileCoords: (Float, Float) -> Unit = { localX, localY ->
        if (isOnline) {
            val resolvedName = tileRegionName ?: fallbackTileRegionName
            onSelectTile(
                MapTapResult.OnlineRegion(
                    gridX = targetGx,
                    gridY = targetGy,
                    localX = localX,
                    localY = localY,
                    regionName = resolvedName,
                    access = resolvedAccess,
                    regionHandle = MapScreenAccessibility.regionHandleForGrid(targetGx, targetGy),
                ),
            )
        } else {
            onSelectTile(MapTapResult.OfflineWater(gx, gy))
        }
    }

    val currentPerformUiAudio by rememberUpdatedState(LocalUiAudioFeedback.current)
    val tileSelectActionLabel = stringResource(R.string.world_map_select_region_center_teleport_action)
    val keyboardActivation = remember(gx, gy, isOnline) { MapTileKeyboardActivation() }

    Box(
        modifier = Modifier
            .offset { IntOffset(spec.topLeftX, spec.topLeftY) }
            .size(tileDp)
            .themedBorder(color = if (isCurrent) cs.primary else cs.outlineVariant, width = if (isCurrent) 2.dp else 0.5.dp, shape = RectangleShape)
            .pointerInput(gx, gy, isOnline, block, regionHandle, tileSpan) {
                detectTapGestures { offset ->
                    val (localX, localY) = MapScreenAccessibility.tileTapToLocalCoords(
                        tapX = offset.x,
                        tapY = offset.y,
                        tileWidth = size.width.toFloat(),
                        tileHeight = size.height.toFloat(),
                    )
                    currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                    selectTileCoords(localX, localY)
                }
            }
            .themedEnabledState(isOnline)
            .onFocusChanged { focusState ->
                if (!focusState.isFocused) keyboardActivation.reset()
            }
            .onKeyEvent { event ->
                keyboardActivation.handle(event, enabled = isOnline) {
                    currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                    selectTileCoords(128f, 128f)
                }
            }
            .linkpointFocusable(shape = RectangleShape, enabled = isOnline)
            .semantics {
                contentDescription = tileDescription
                role = Role.Button
                if (isOnline) {
                    onClick(label = tileSelectActionLabel) {
                        currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                        selectTileCoords(128f, 128f)
                        true
                    }
                } else {
                    disabled()
                }
            }
            .testTag("map_tile_${gx}_$gy"),
    ) {
        if (isOnline || (worldZoomLevel > 1 && tileUrl != null)) {
            when {
                tileUrl != null && mapTileLoader != null -> {
                    if (onTileDisposed != null) {
                        DisposableEffect(tileUrl, onTileDisposed) {
                            onDispose { onTileDisposed(tileUrl) }
                        }
                    }
                    MapTileImage(
                        tileUrl = tileUrl,
                        mapTileLoader = mapTileLoader,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onLoadStateChange = onTileLoadStateChange?.let { callback ->
                            { state -> callback(tileUrl, state, isOnline) }
                        },
                        fallback = {
                            if (isCurrent && localTerrainTile != null) {
                                Image(
                                    bitmap = localTerrainTile,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(cs.surfaceContainerHigh),
                                )
                            }
                        },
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
            if (tileSizePx >= 64f && isOnline && !tileRegionName.isNullOrBlank()) {
                val look = LocalLinkpointLook.current
                Text(
                    text = tileRegionName,
                    style = MaterialTheme.typography.labelSmall,
                    color = mapPalette.overlayInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(LocalLinkpointDensity.current.microSpacing)
                        .background(
                            resolveMapBadgeScrimColor(mapPalette.overlayScrim, look),
                            look.chipShape,
                        )
                        .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp),
                )
            }
        } else if (tileSizePx >= 96f && (gx + gy) % 2 == 0) {
            Text(
                text = stringResource(R.string.world_map_offline_water),
                style = MaterialTheme.typography.labelSmall,
                color = mapPalette.waterChromeAccent,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(mapPalette.water)
                    .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp),
            )
        }
    }
}

@Composable
internal fun WorldMapLiveOverlay(
    viewport: WorldMapViewport,
    canvasSize: IntSize,
    region: RegionInfo,
    trackedFriend: TrackedFriendLocation?,
    agentPositionFlow: StateFlow<Vec3?>,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>> = emptyMap(),
    displayTileSizePx: Float = viewport.tileSizePx,
    overlayLayers: WorldMapOverlayLayers = WorldMapOverlayLayers.DEFAULT,
    photoMemoryPins: List<WorldMapPhotoMemoryPin> = emptyList(),
    onSelectPhotoMemoryPin: (WorldMapPhotoMemoryPin) -> Unit = {},
    onComposed: (() -> Unit)? = null,
    overlayContent: @Composable (
        agentPosState: State<Vec3?>,
        nearbyState: State<List<NearbyAvatar>>,
    ) -> Unit = { agentPosState, nearbyState ->
        WorldMapLiveOverlayContent(
            viewport = viewport,
            canvasSize = canvasSize,
            region = region,
            trackedFriend = trackedFriend,
            agentPosState = agentPosState,
            nearbyState = nearbyState,
            mapItems = mapItems,
            displayTileSizePx = displayTileSizePx,
            overlayLayers = overlayLayers,
            photoMemoryPins = photoMemoryPins,
            onSelectPhotoMemoryPin = onSelectPhotoMemoryPin,
        )
    },
) {
    onComposed?.invoke()
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    overlayContent(agentPosState, nearbyState)
}

@Composable
private fun WorldMapLiveOverlayContent(
    viewport: WorldMapViewport,
    canvasSize: IntSize,
    region: RegionInfo,
    trackedFriend: TrackedFriendLocation?,
    agentPosState: State<Vec3?>,
    nearbyState: State<List<NearbyAvatar>>,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    displayTileSizePx: Float,
    overlayLayers: WorldMapOverlayLayers = WorldMapOverlayLayers.DEFAULT,
    photoMemoryPins: List<WorldMapPhotoMemoryPin> = emptyList(),
    onSelectPhotoMemoryPin: (WorldMapPhotoMemoryPin) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val isPipBoy = LocalLinkpointLayout.current.navChrome == NavChrome.PIP_BOY
    val mapPalette = remember(lp) { lp.mapCartographicPalette() }
    val pipBoyTokens = remember(cs, lp) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
        )
    }
    val pinPalette = rememberWorldMapPinPalette()
    val reticleHalo = pinPalette.halo
    val reticleInk = cs.primary
    val friendBeaconInk = cs.tertiary

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .testTag("map_center_reticle"),
    ) {
        val cw = size.width
        val ch = size.height

        drawPipBoyMapScopeOverlay(
            isPipBoy = isPipBoy,
            primary = pipBoyTokens.scopeCardinalTick,
            reticleStroke = pipBoyTokens.scopeMinorTick,
            crosshairColor = pipBoyTokens.scopeCrosshair,
            haloColor = pipBoyTokens.scopeHalo,
        )

        // Nearby avatars rendered as green circles on the current region
        if (overlayLayers.showPeople) {
            for (a in nearbyState.value) {
                val ax = region.gridX + (a.x / 256f).coerceIn(0f, 1f)
                val ay = region.gridY + (a.y / 256f).coerceIn(0f, 1f)
                val pt = viewport.gridToScreen(ax, ay, cw, ch)
                drawWorldMapPin(
                    center = pt,
                    shape = WorldMapPinShape.CIRCLE,
                    fillColor = pinPalette.people,
                    haloColor = reticleHalo,
                    radius = 3.8f,
                )
            }
        }

        // Remote region agent dots, infohubs/telehubs, land-for-sale, and rated event markers from MapItemReply
        for ((_, itemsByType) in mapItems) {
            if (overlayLayers.showPeople) {
                val remoteAgents = itemsByType[MapItemType.AGENT_LOCATIONS].orEmpty()
                for (item in remoteAgents) {
                    if (item.gridX == region.gridX && item.gridY == region.gridY) continue
                    val pt = viewport.gridToScreen(
                        item.gridX + (item.localX / 256f).coerceIn(0f, 1f),
                        item.gridY + (item.localY / 256f).coerceIn(0f, 1f),
                        cw,
                        ch,
                    )
                    drawWorldMapPin(
                        center = pt,
                        shape = WorldMapPinShape.CIRCLE,
                        fillColor = pinPalette.people,
                        haloColor = reticleHalo,
                        radius = 3.4f,
                    )
                }
            }
            if (overlayLayers.showInfohubs) {
                for (hubType in listOf(MapItemType.TELEHUB, MapItemType.INFOHUB)) {
                    for (hub in itemsByType[hubType].orEmpty()) {
                        val pt = viewport.gridToScreen(
                            hub.gridX + (hub.localX / 256f).coerceIn(0f, 1f),
                            hub.gridY + (hub.localY / 256f).coerceIn(0f, 1f),
                            cw,
                            ch,
                        )
                        drawWorldMapPin(
                            center = pt,
                            shape = WorldMapPinShape.DIAMOND,
                            fillColor = pinPalette.infohub,
                            haloColor = reticleHalo,
                            radius = 5.2f,
                        )
                    }
                }
            }
            if (overlayLayers.showLandForSale) {
                for (landType in listOf(
                    MapItemType.LAND_FOR_SALE,
                    MapItemType.LAND_FOR_SALE_OLD,
                    MapItemType.ADULT_LAND_FOR_SALE,
                )) {
                    for (land in itemsByType[landType].orEmpty()) {
                        val pt = viewport.gridToScreen(
                            land.gridX + (land.localX / 256f).coerceIn(0f, 1f),
                            land.gridY + (land.localY / 256f).coerceIn(0f, 1f),
                            cw,
                            ch,
                        )
                        drawWorldMapPin(
                            center = pt,
                            shape = WorldMapPinShape.SQUARE,
                            fillColor = pinPalette.landForSale,
                            haloColor = reticleHalo,
                            radius = 4.5f,
                        )
                    }
                }
            }
            if (overlayLayers.showGeneralEvents) {
                for (ev in itemsByType[MapItemType.PG_EVENT].orEmpty()) {
                    val pt = viewport.gridToScreen(
                        ev.gridX + (ev.localX / 256f).coerceIn(0f, 1f),
                        ev.gridY + (ev.localY / 256f).coerceIn(0f, 1f),
                        cw,
                        ch,
                    )
                    drawWorldMapPin(
                        center = pt,
                        shape = WorldMapPinShape.TRIANGLE,
                        fillColor = pinPalette.generalEvent,
                        haloColor = reticleHalo,
                        radius = 5.4f,
                    )
                }
            }
            if (overlayLayers.showModerateEvents) {
                for (ev in itemsByType[MapItemType.MATURE_EVENT].orEmpty()) {
                    val pt = viewport.gridToScreen(
                        ev.gridX + (ev.localX / 256f).coerceIn(0f, 1f),
                        ev.gridY + (ev.localY / 256f).coerceIn(0f, 1f),
                        cw,
                        ch,
                    )
                    drawWorldMapPin(
                        center = pt,
                        shape = WorldMapPinShape.TRIANGLE,
                        fillColor = pinPalette.moderateEvent,
                        haloColor = reticleHalo,
                        radius = 5.4f,
                    )
                }
            }
            if (overlayLayers.showAdultEvents) {
                for (ev in itemsByType[MapItemType.ADULT_EVENT].orEmpty()) {
                    val pt = viewport.gridToScreen(
                        ev.gridX + (ev.localX / 256f).coerceIn(0f, 1f),
                        ev.gridY + (ev.localY / 256f).coerceIn(0f, 1f),
                        cw,
                        ch,
                    )
                    drawWorldMapPin(
                        center = pt,
                        shape = WorldMapPinShape.TRIANGLE,
                        fillColor = pinPalette.adultEvent,
                        haloColor = reticleHalo,
                        radius = 5.4f,
                    )
                }
            }
        }

        // Geo-tagged Photo Memories pins grouped per region
        if (overlayLayers.showPhotoMemories && photoMemoryPins.isNotEmpty()) {
            for (pin in photoMemoryPins) {
                val pt = viewport.gridToScreen(
                    pin.gridX + (pin.representativeX / 256f).coerceIn(0f, 1f),
                    pin.gridY + (pin.representativeY / 256f).coerceIn(0f, 1f),
                    cw,
                    ch,
                )
                drawWorldMapPin(
                    center = pt,
                    shape = WorldMapPinShape.STAR,
                    fillColor = pinPalette.photoMemory,
                    haloColor = reticleHalo,
                    radius = 6.2f,
                )
            }
        }

        // Tracked friend live beacon ring
        val locatedFriend = trackedFriend?.takeIf { it.status == TrackedFriendLocation.Status.LOCATED }
        if (locatedFriend != null) {
            val fx = locatedFriend.gridX + (locatedFriend.localX / 256f).coerceIn(0f, 1f)
            val fy = locatedFriend.gridY + (locatedFriend.localY / 256f).coerceIn(0f, 1f)
            val fPt = viewport.gridToScreen(fx, fy, cw, ch)
            val beaconRadius = (displayTileSizePx * 0.16f).coerceIn(10f, 20f)
            drawCircle(friendBeaconInk.copy(alpha = 0.22f), radius = beaconRadius * 1.45f, center = fPt)
            drawCircle(reticleHalo, radius = beaconRadius, center = fPt, style = Stroke(width = 4.5f))
            drawCircle(friendBeaconInk, radius = beaconRadius, center = fPt, style = Stroke(width = 2.5f))
            drawCircle(friendBeaconInk, radius = 4f, center = fPt)
        }

        // Current avatar reticle
        val selfPos = agentPosState.value
        val selfGridX = region.gridX + (selfPos?.x?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
        val selfGridY = region.gridY + (selfPos?.y?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
        val selfPt = viewport.gridToScreen(selfGridX, selfGridY, cw, ch)
        val ringRadius = (displayTileSizePx * 0.14f).coerceIn(8f, 18f)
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

    if (overlayLayers.showPhotoMemories && photoMemoryPins.isNotEmpty()) {
        WorldMapPhotoMemoryPinTargets(
            pins = photoMemoryPins,
            viewport = viewport,
            canvasSize = canvasSize,
            onSelectPin = onSelectPhotoMemoryPin,
        )
    }

    // "YOU" badge anchored below current avatar reticle; reads agentPosState in layout phase only
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        modifier = Modifier
            .offset {
                val badgeSelfPos = agentPosState.value
                val selfGridX = region.gridX + (badgeSelfPos?.x?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
                val selfGridY = region.gridY + (badgeSelfPos?.y?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
                val selfScreen = viewport.gridToScreen(
                    selfGridX,
                    selfGridY,
                    canvasSize.width.toFloat().coerceAtLeast(1f),
                    canvasSize.height.toFloat().coerceAtLeast(1f),
                )
                IntOffset((selfScreen.x - 18f).roundToInt(), (selfScreen.y + 18f).roundToInt())
            }
            .testTag("map_center_badge"),
        shape = look.chipShape,
        containerColor = mapPalette.badgeBackground,
        contentColor = mapPalette.badgeForeground,
        borderColor = mapPalette.badgeForeground,
    ) {
        Text(
            text = stringResource(R.string.world_map_center_badge_you),
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
        )
    }
}

@Composable
internal fun MapInspectorSubtitle(
    selectedTarget: MapTapResult.OnlineRegion?,
    region: RegionInfo,
    agentPositionFlow: StateFlow<Vec3?>,
    modifier: Modifier = Modifier,
    resolvedX: Float? = null,
    resolvedY: Float? = null,
    resolvedZ: Float? = null,
    onComposed: (() -> Unit)? = null,
    ratingLabel: @Composable (RegionRatingKind) -> String = { localizedRegionRatingLabel(it) },
    content: @Composable (String) -> Unit = { subtitle ->
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
    },
) {
    onComposed?.invoke()
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val integerCoords by remember(agentPosState) {
        derivedStateOf {
            agentPosState.value?.let { Triple(it.x.toInt(), it.y.toInt(), it.z.toInt()) }
        }
    }
    val headerSubtitle = if (selectedTarget != null) {
        val sx = (resolvedX ?: selectedTarget.localX).toInt()
        val sy = (resolvedY ?: selectedTarget.localY).toInt()
        val sz = resolvedZ?.toInt() ?: (integerCoords?.third ?: SlurlParser.DEFAULT_Z)
        "${selectedTarget.regionName} ($sx, $sy, $sz) · ${ratingLabel(MapTiles.ratingKind(selectedTarget.access))} · region ${selectedTarget.gridX}, ${selectedTarget.gridY}"
    } else {
        val posText = integerCoords?.let { (ix, iy, iz) -> " ($ix, $iy, $iz)" }.orEmpty()
        "${region.name ?: "—"}$posText · ${ratingLabel(MapTiles.ratingKind(region.access))} · region ${region.gridX}, ${region.gridY}"
    }
    content(headerSubtitle)
}

@Composable
internal fun MiniMapView(
    availW: Dp,
    region: RegionInfo,
    mapServerUrl: String?,
    localTerrainTile: ImageBitmap?,
    agentPositionFlow: StateFlow<Vec3?>,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    snack: SnackbarHostState,
    onRecenter: () -> Unit,
    onTeleportHome: () -> Unit,
    onBookmark: () -> Unit,
    modifier: Modifier = Modifier,
    isConnected: Boolean = true,
    mapTileLoader: MapTileLoader? = null,
    headingDegreesFlow: StateFlow<Int?> = remember { kotlinx.coroutines.flow.MutableStateFlow(null) },
    drawDistanceMetersFlow: StateFlow<Float> = remember { kotlinx.coroutines.flow.MutableStateFlow(128f) },
    hideLocation: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val isPipBoy = LocalLinkpointLayout.current.navChrome == NavChrome.PIP_BOY
    val pipBoyAccent = if (isPipBoy) {
        resolvePipBoyTacticalAccentColor(accentColor = cs.primary, surfaceBackground = cs.background)
    } else {
        cs.primary
    }
    val mapPalette = remember(lp) { lp.mapCartographicPalette() }
    val miniTileUrl = remember(region.gridX, region.gridY, mapServerUrl) {
        MapTiles.tileUrl(region.gridX, region.gridY, mapServerUrl)
    }
    var miniTileLoadState by remember(miniTileUrl) { mutableStateOf<MapTileLoadState?>(null) }
    val miniSize = minOf(availW - 64.dp, 180.dp).coerceAtLeast(136.dp)
    val miniCanvasCd = stringResource(
        R.string.world_map_mini_title,
        if (hideLocation) "—" else region.name.orEmpty(),
    )

    Column(
        modifier = modifier
            .widthIn(max = 320.dp)
            .testTag("map_mini_view"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MapMiniReadout(
            regionName = region.name,
            agentPositionFlow = agentPositionFlow,
            headingDegreesFlow = headingDegreesFlow,
            drawDistanceMetersFlow = drawDistanceMetersFlow,
            hideLocation = hideLocation,
            modifier = Modifier.fillMaxWidth(),
        )
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = Modifier.fillMaxWidth(),
            shape = look.cardShape,
            containerColor = look.tileSurface,
            border = look.cardBorder,
            borderColor = cs.outlineVariant,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(LocalLinkpointDensity.current.screenPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (!isConnected) {
                    SimulatorReconnectingBanner(testTag = "map_reconnecting_banner")
                }
                Box(
                    modifier = Modifier
                        .size(miniSize)
                        .align(Alignment.CenterHorizontally)
                        .clip(look.tileShape)
                        .themedBorder(color = if (isPipBoy) pipBoyAccent else cs.outlineVariant, shape = look.tileShape)
                        .background(pipBoyMapBackdropColor(isPipBoy = isPipBoy, background = cs.background))
                        .pipBoyTacticalPanelFrame(enabled = isPipBoy, color = pipBoyAccent)
                        .semantics { contentDescription = miniCanvasCd }
                        .testTag("map_mini_canvas"),
                ) {
                    when {
                        miniTileUrl != null && mapTileLoader != null -> {
                            MapTileImage(
                                tileUrl = miniTileUrl,
                                mapTileLoader = mapTileLoader,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                                onLoadStateChange = { miniTileLoadState = it },
                                fallback = {
                                    if (localTerrainTile != null) {
                                        Image(
                                            bitmap = localTerrainTile,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Box(Modifier.fillMaxSize().background(cs.surfaceContainerHigh))
                                    }
                                },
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
                    PipBoyMapTerrainScrimOverlay(
                        isPipBoy = isPipBoy,
                        background = cs.background,
                        isLight = lp.isLight,
                        testTagValue = "map_mini_pipboy_scrim",
                    )
                    MiniMapRadarCanvas(
                        agentPositionFlow = agentPositionFlow,
                        nearbyFlow = nearbyFlow,
                        modifier = Modifier.fillMaxSize(),
                    )
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(LocalLinkpointDensity.current.compactSpacing),
                        shape = look.chipShape,
                        containerColor = resolveMapBadgeScrimColor(mapPalette.overlayScrim, look),
                    ) {
                        Text(
                            text = stringResource(R.string.world_map_mini_north),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = mapPalette.overlayInk,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                        )
                    }
                    MiniMapNearbyCountBadge(
                        nearbyFlow = nearbyFlow,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(LocalLinkpointDensity.current.compactSpacing),
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.world_map_mini_status_north_up),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = look.monoFontFamily,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("map_mini_status_line"),
                    )
                    if (miniTileLoadState == MapTileLoadState.UNAVAILABLE) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            modifier = Modifier
                                .semantics(mergeDescendants = true) {}
                                .linkpointPoliteStatus()
                                .testTag("map_mini_tile_fallback_notice"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Status.Warning,
                                contentDescription = null,
                                tint = cs.secondary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(R.string.world_map_tile_status_cdn_unreachable),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = look.monoFontFamily,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = cs.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = 8.dp,
                    verticalSpacing = 8.dp,
                ) {
                    ThemedButton(
                        onClick = onRecenter,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("map_mini_recenter_button"),
                        variant = ThemedButtonVariant.TONAL,
                    ) {
                        Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.world_map_mini_recenter))
                    }
                    ThemedButton(
                        enabled = isConnected,
                        onClick = onTeleportHome,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("map_mini_home_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Nav.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.world_map_mini_home))
                    }
                    ThemedButton(
                        enabled = isConnected,
                        onClick = onBookmark,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("map_mini_bookmark_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(Icons.Filled.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.world_map_mini_bookmark))
                    }
                }
            }
        }
        LinkpointSnackbarHost(snack)
    }
}

@Composable
internal fun MiniMapRadarCanvas(
    agentPositionFlow: StateFlow<Vec3?>,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val isPipBoy = LocalLinkpointLayout.current.navChrome == NavChrome.PIP_BOY
    val pipBoyTokens = remember(cs, lp) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
        )
    }
    val okColor = lp.ok
    val reticleHalo = cs.surface
    val reticleInk = cs.primary
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    Canvas(modifier = modifier) {
        val cw = size.width
        val ch = size.height
        drawPipBoyMapScopeOverlay(
            isPipBoy = isPipBoy,
            primary = pipBoyTokens.scopeCardinalTick,
            reticleStroke = pipBoyTokens.scopeMinorTick,
            crosshairColor = pipBoyTokens.scopeCrosshair,
            haloColor = pipBoyTokens.scopeHalo,
        )
        for (a in nearbyState.value) {
            val ax = (a.x / 256f).coerceIn(0f, 1f) * cw
            val ay = (1f - (a.y / 256f).coerceIn(0f, 1f)) * ch
            drawCircle(reticleHalo, radius = 5.5f, center = Offset(ax, ay))
            drawCircle(okColor, radius = 3.8f, center = Offset(ax, ay))
        }
        val selfPos = agentPosState.value
        val sx = ((selfPos?.x ?: 128f).coerceIn(0f, 255f) / 256f) * cw
        val sy = (1f - ((selfPos?.y ?: 128f).coerceIn(0f, 255f) / 256f)) * ch
        val selfPt = Offset(sx, sy)
        drawCircle(reticleHalo, radius = 10f, center = selfPt, style = Stroke(width = 3.5f))
        drawCircle(reticleInk, radius = 10f, center = selfPt, style = Stroke(width = 2f))
        drawCircle(reticleInk, radius = 3f, center = selfPt)
    }
}

/**
 * Resolves the map badge scrim fill for World Map tile region labels and the Mini-Map North badge:
 * solid `1.0f` alpha when [ResolvedLook.hudOverlaySurfaceAlpha] requests opaque overlays (Brutalist),
 * and [MAP_LABEL_SCRIM_ALPHA] (`0.78f`) for non-Brutalist layout packs.
 */
internal fun resolveMapBadgeScrimColor(
    overlayScrim: Color,
    look: ResolvedLook,
): Color = overlayScrim.copy(
    alpha = if (look.hudOverlaySurfaceAlpha >= 1f) 1f else MAP_LABEL_SCRIM_ALPHA,
)

@Composable
internal fun MiniMapNearbyCountBadge(
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    modifier: Modifier = Modifier,
    onComposed: (() -> Unit)? = null,
    content: @Composable (Int) -> Unit = { nearbyCount ->
        val cs = MaterialTheme.colorScheme
        val look = LocalLinkpointLook.current
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            modifier = modifier,
            shape = look.chipShape,
            containerColor = cs.hudOverlaySurface(look),
            borderColor = cs.outlineVariant,
        ) {
            Text(
                text = pluralStringResource(R.plurals.world_map_mini_status, nearbyCount, nearbyCount),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
            )
        }
    },
) {
    onComposed?.invoke()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    val nearbyCount by remember(nearbyState) {
        derivedStateOf { nearbyState.value.size }
    }
    content(nearbyCount)
}

@Composable
internal fun WorldMapSimInfoSection(
    selectedTarget: MapTapResult.OnlineRegion?,
    region: RegionInfo,
    agentPositionFlow: StateFlow<Vec3?>,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    overlayLayers: WorldMapOverlayLayers = WorldMapOverlayLayers.DEFAULT,
    activeBeacon: WorldBeacon?,
    mapDestinationBeacon: MapTapResult.OnlineRegion?,
    onTeleport: (WorldMapSimInfoSnapshot) -> Unit,
    onToggleBeacon: (WorldMapSimInfoSnapshot, Boolean) -> Unit,
    onCopySlurl: (WorldMapSimInfoSnapshot) -> Unit,
    onRefreshInfo: (WorldMapSimInfoSnapshot) -> Unit,
    onSelectMapItem: (WorldMapSimInfoSnapshot, MapItemInfo) -> Unit,
) {
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    val integerAgentCoords by remember(agentPosState) {
        derivedStateOf {
            val pos = agentPosState.value
            Triple(
                (pos?.x ?: 128f).toInt(),
                (pos?.y ?: 128f).toInt(),
                (pos?.z ?: 30f).toInt(),
            )
        }
    }
    val nearbyCount by remember(nearbyState) {
        derivedStateOf { nearbyState.value.size }
    }
    val (agentX, agentY, agentZ) = integerAgentCoords
    val simInfoSnapshot = remember(
        selectedTarget,
        region,
        agentX,
        agentY,
        agentZ,
        nearbyCount,
        mapBlocks,
        mapItems,
        overlayLayers,
    ) {
        WorldMapSimInfoFormatter.buildSnapshot(
            selectedTarget = selectedTarget,
            currentRegion = region,
            agentLocalX = agentX.toFloat(),
            agentLocalY = agentY.toFloat(),
            agentLocalZ = agentZ.toFloat(),
            nearbyCount = nearbyCount,
            mapBlocks = mapBlocks,
            mapItemsByRegion = mapItems,
            overlayLayers = overlayLayers,
        )
    }
    val isBeaconHere = (activeBeacon != null && simInfoSnapshot.isCurrentRegion) ||
        (mapDestinationBeacon?.regionHandle == simInfoSnapshot.regionHandle)
    WorldMapSimInfoCard(
        snapshot = simInfoSnapshot,
        isBeaconActive = isBeaconHere,
        onTeleport = { onTeleport(simInfoSnapshot) },
        onToggleBeacon = { onToggleBeacon(simInfoSnapshot, isBeaconHere) },
        onCopySlurl = { onCopySlurl(simInfoSnapshot) },
        onRefreshInfo = { onRefreshInfo(simInfoSnapshot) },
        onSelectMapItem = { item -> onSelectMapItem(simInfoSnapshot, item) },
    )
}

@Composable
internal fun MapSlurlQrSheet(
    agentPositionFlow: StateFlow<Vec3?>,
    qrRegion: String,
    qrX: Int,
    qrY: Int,
    parsedZ: Int?,
    fallbackZ: Int,
    qrGridHost: String?,
    onCopySlurl: (String) -> Unit,
    onDismiss: () -> Unit,
    onScanQrClick: () -> Unit,
) {
    val agentPos by agentPositionFlow.collectAsStateWithLifecycle()
    val qrZ = parsedZ ?: (agentPos?.z?.toInt() ?: fallbackZ)
    val canonicalSlurl = PairingPayloadCodec.encodeSlurl(
        regionName = qrRegion,
        x = qrX,
        y = qrY,
        z = qrZ,
        gridHost = qrGridHost,
    )
    QrPairingSheet(
        title = stringResource(R.string.qr_sheet_title_slurl),
        qrPayload = canonicalSlurl,
        summaryRows = listOfNotNull(
            QrSummaryRow(stringResource(R.string.qr_summary_destination), "$qrRegion ($qrX, $qrY, $qrZ)"),
            canonicalSlurl?.let { QrSummaryRow(stringResource(R.string.qr_summary_slurl), it) },
        ),
        isSensitive = false,
        copyActionLabel = stringResource(R.string.qr_copy_slurl),
        onCopyClick = {
            canonicalSlurl?.let(onCopySlurl)
        },
        onDismiss = onDismiss,
        onScanQrClick = onScanQrClick,
    )
}

private fun snapshotAgentZ(host: ViewerHost): Float? = host.session.agentPosition.value?.z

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

internal fun copyPhotoMemorySlurl(
    slurl: String,
    clipLabel: String,
    copiedMessage: String,
    clipboard: Clipboard,
    scope: CoroutineScope,
    snack: SnackbarHostState,
) {
    scope.launch {
        clipboard.setClipEntry(
            ClipData.newPlainText(clipLabel, slurl).toClipEntry(),
        )
        snack.currentSnackbarData?.dismiss()
        snack.showSnackbar(copiedMessage)
    }
}
