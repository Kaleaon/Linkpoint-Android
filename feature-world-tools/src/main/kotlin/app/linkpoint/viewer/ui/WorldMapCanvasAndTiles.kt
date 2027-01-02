package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.MapItemInfo
import app.linkpoint.core.tools.ContiguousRoute
import app.linkpoint.core.tools.ExplorationContinents
import app.linkpoint.core.tools.ExplorationProgressSummary
import app.linkpoint.core.tools.LocalCoordinates
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.RouteGuidance
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.VisitedRegionRecord
import app.linkpoint.viewer.data.drawDistanceMeters
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.MovableFocusController
import app.linkpoint.viewer.ui.components.PipBoyMapTerrainScrimOverlay
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.pipBoyMapBackdropColor
import app.linkpoint.viewer.ui.components.pipBoyTacticalPanelFrame
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.rememberPipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun WorldMapCanvasPanel(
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
    doubleTapTeleportEnabled: Boolean = true,
    onDoubleTapTile: (MapTapResult) -> Unit = {},
    isCompactPortrait: Boolean = false,
    showFloatingSearch: Boolean = false,
    isMiniMap: Boolean = false,
    hideLocation: Boolean = false,
    reservedBottomDp: Float = 0f,
    isConnected: Boolean = true,
    destination: String = "",
    parsedDestination: SlurlDestination? = null,
    parsedLocalCoordinates: LocalCoordinates? = null,
    onJumpToCoordinates: (LocalCoordinates) -> Unit = {},
    onUserSearchInputChange: (String) -> Unit = {},
    onTriggerRegionSearch: (String, Boolean, SlurlDestination?) -> Unit = { _, _, _ -> },
    onSelectSearchResult: (MapBlockInfo) -> Unit = {},
    visitedRegions: Map<Pair<Int, Int>, VisitedRegionRecord> = emptyMap(),
    recentVisitedTrail: List<VisitedRegionRecord> = emptyList(),
    explorationSummary: ExplorationProgressSummary = ExplorationContinents.summarize(emptyMap()),
    activeRoute: ContiguousRoute? = null,
    routeGuidance: RouteGuidance? = null,
    suppressExplorationOverlays: Boolean = false,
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
        val latestOnSelectTile by rememberUpdatedState(onSelectTile)
        val latestOnDoubleTapTile by rememberUpdatedState(onDoubleTapTile)
        val photoPinHitRadiusPx = with(LocalDensity.current) { 28.dp.toPx() }
        val mapClipboard = LocalClipboard.current
        val mapContext = LocalContext.current
        val mapScope = rememberCoroutineScope()
        val mapDisconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
        var canvasDirectlyFocused by remember { mutableStateOf(false) }
        var mapNavigationActive by remember { mutableStateOf(false) }
        val currentRegionLabel = r.name?.trim()?.takeIf { it.isNotEmpty() } ?: "${r.gridX}, ${r.gridY}"
        val zoomPercent = MapScreenAccessibility.formatWorldMapZoomPercent(effectiveViewport.tileSizePx)
        val worldMapCanvasCd = stringResource(FeatureWorldToolsR.string.world_map_canvas_cd)
        val baseCanvasState = stringResource(
            FeatureWorldToolsR.string.world_map_canvas_state,
            currentRegionLabel,
            zoomPercent,
        )
        val worldMapCanvasState = if (mapNavigationActive) {
            stringResource(FeatureWorldToolsR.string.world_map_navigation_mode_active_state, baseCanvasState)
        } else {
            baseCanvasState
        }
        val panNorthLabel = stringResource(FeatureWorldToolsR.string.world_map_action_pan_north)
        val panSouthLabel = stringResource(FeatureWorldToolsR.string.world_map_action_pan_south)
        val panEastLabel = stringResource(FeatureWorldToolsR.string.world_map_action_pan_east)
        val panWestLabel = stringResource(FeatureWorldToolsR.string.world_map_action_pan_west)
        val zoomInLabel = stringResource(FeatureWorldToolsR.string.world_map_action_zoom_in)
        val zoomOutLabel = stringResource(FeatureWorldToolsR.string.world_map_action_zoom_out)
        val recenterLabel = stringResource(FeatureWorldToolsR.string.world_map_action_recenter)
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
            performUiAudio = { latestPerformUiAudio(it) },
        )
        val mapLook = LocalLinkpointLook.current
        val isPipBoyMap = LocalLinkpointLayout.current.navChrome == NavChrome.PIP_BOY
        val pipBoyMapAccent = if (isPipBoyMap) {
            rememberPipBoyTacticalAccentColor(
                accentColor = cs.primary,
                surfaceBackground = cs.background,
                look = mapLook,
            )
        } else {
            cs.primary
        }
        val chromeModifier = if (isCompactPortrait) {
            Modifier.pipBoyTacticalPanelFrame(enabled = isPipBoyMap, color = pipBoyMapAccent)
        } else {
            Modifier
                .clip(mapLook.tileShape)
                .themedBorder(
                    color = resolveWorldMapCanvasBorderColor(
                        look = mapLook,
                        colorScheme = cs,
                        isPipBoy = isPipBoyMap,
                        pipBoyAccent = pipBoyMapAccent,
                    ),
                    shape = mapLook.tileShape,
                )
                .pipBoyTacticalPanelFrame(enabled = isPipBoyMap, color = pipBoyMapAccent)
        }

        val floatingSearchFocusController = remember { MovableFocusController(null) }
        val floatingSearchBarSlot = rememberMovableSlot(focusController = floatingSearchFocusController) { searchBarModifier ->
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
                modifier = searchBarModifier,
                inputModifier = Modifier.worldTextInputFocus(host.worldInput),
            )
        }

        BoxWithConstraints(
            modifier = mod
                .then(chromeModifier)
                .background(pipBoyMapBackdropColor(isPipBoy = isPipBoyMap, background = cs.background))
                .clipToBounds()
                .onFocusChanged { focusState ->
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
                .pointerInput(r.handle, doubleTapTeleportEnabled) {
                    detectTapGestures(
                        onDoubleTap = if (doubleTapTeleportEnabled) {
                            { offset ->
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
                                        latestOnDoubleTapTile(it)
                                    },
                                )
                            }
                        } else {
                            null
                        },
                        onTap = { offset ->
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
                                    latestOnSelectTile(it)
                                },
                            )
                        },
                    )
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
                doubleTapTeleportEnabled = doubleTapTeleportEnabled,
                onDoubleTapTile = onDoubleTapTile,
                worldZoomLevel = worldZoomLevel,
                tileSpan = tileSpan,
                displayTileSizePx = viewport.tileSizePx,
                maxHalfSpan = tierDefaults.worldMapRenderHalfSpan,
                showRegionLabels = !isMiniMap,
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
                nearbyFlow = host.visibleNearby,
                mapItems = mapItems,
                displayTileSizePx = viewport.tileSizePx,
                overlayLayers = overlayLayers,
                photoMemoryPins = photoMemoryPins,
                onSelectPhotoMemoryPin = { selectedPhotoMemoryPin = it },
                visitedRegions = visitedRegions,
                activeRoute = activeRoute,
                suppressExplorationOverlays = suppressExplorationOverlays,
            )

            WorldMapCanvasPinsOverlay(
                effectiveViewport = effectiveViewport,
                canvasSize = canvasSize,
                trackedFriend = trackedFriend,
                displayLandmarks = displayLandmarks,
                visibleBounds = visibleBounds,
                mapBlocks = mapBlocks,
                selectedTarget = selectedTarget,
                onSelectTarget = { selectedTarget = it },
                onDestinationChange = onDestinationChange,
            )

            val resolvedZoomStackLayout = MapScreenAccessibility.resolveZoomStackLayout(
                availableCanvasHeightDp = maxHeight.value,
                reservedBottomDp = reservedBottomDp,
            )
            val zoomStackLayout = resolveMapZoomStackLayoutForWidth(
                resolvedLayout = resolvedZoomStackLayout,
                availableWidth = maxWidth,
            )
            val floatingSearchEndInset = when (zoomStackLayout) {
                MapScreenAccessibility.MapZoomStackLayout.VERTICAL -> 64.dp
                MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 -> 112.dp
                MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL -> 8.dp
            }
            val floatingSearchTopInset = when (zoomStackLayout) {
                MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL -> 62.dp
                else -> 8.dp
            }
            val placeFloatingSearchAndHudSideBySide = shouldPlaceMapSearchAndHudSideBySide(
                availableWidth = maxWidth - 8.dp - floatingSearchEndInset,
                availableHeight = maxHeight,
            )
            floatingSearchFocusController.onTransitionKey(isMiniMap to placeFloatingSearchAndHudSideBySide)

            WorldMapCanvasHudOverlay(
                host = host,
                uiState = uiState,
                r = r,
                worldZoomLevel = worldZoomLevel,
                mapBlocksLoading = mapBlocksLoading,
                tileStatus = tileStatus,
                isMiniMap = isMiniMap,
                isCompactPortrait = isCompactPortrait,
                showFloatingSearch = showFloatingSearch,
                hideLocation = hideLocation,
                floatingSearchTopInset = floatingSearchTopInset,
                floatingSearchEndInset = floatingSearchEndInset,
                placeFloatingSearchAndHudSideBySide = placeFloatingSearchAndHudSideBySide,
                floatingSearchBarSlot = floatingSearchBarSlot,
                onSelectSearchResult = onSelectSearchResult,
                parsedLocalCoordinates = parsedLocalCoordinates,
                onJumpToCoordinates = onJumpToCoordinates,
                explorationSummary = explorationSummary,
                routeGuidance = routeGuidance,
                suppressExplorationOverlays = suppressExplorationOverlays,
            )

            // 3. Adaptive Top-Right Zoom, Recenter & Map Controls Pill (at most 4 floating controls, 48.dp targets)
            WorldMapAdaptiveZoomStack(
                layout = zoomStackLayout,
                showControlsSheet = showMapControlsSheet || showLegendSheet,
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
                onOpenControls = { showMapControlsSheet = true },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (isCompactPortrait) LocalLinkpointDensity.current.menuItemVerticalPadding else LocalLinkpointDensity.current.listSpacing),
            )

            WorldMapCanvasSheetsHost(
                host = host,
                uiState = uiState,
                mapBlocks = mapBlocks,
                mapBlocksLoading = mapBlocksLoading,
                visibleBounds = visibleBounds,
                tileSpan = tileSpan,
                updateOverlayLayers = updateOverlayLayers,
                onJumpGridXInputChange = onJumpGridXInputChange,
                onJumpGridYInputChange = onJumpGridYInputChange,
                onDestinationChange = onDestinationChange,
                explorationSummary = explorationSummary,
                recentVisitedTrail = recentVisitedTrail,
                suppressExplorationOverlays = suppressExplorationOverlays,
                selectedPhotoMemoryPin = selectedPhotoMemoryPin,
                onSelectedPhotoMemoryPinChange = { selectedPhotoMemoryPin = it },
                activeAccountScope = activeAccountScope,
                mapDisconnectedMsg = mapDisconnectedMsg,
                mapContext = mapContext,
                mapClipboard = mapClipboard,
                mapScope = mapScope,
                snack = snack,
            )

            if (mapNavigationActive) {
                WorldMapReticleOverlay(modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}

@Composable
private fun BoxScope.WorldMapCanvasHudOverlay(
    host: ViewerHost,
    uiState: MapUiState,
    r: RegionInfo,
    worldZoomLevel: Int,
    mapBlocksLoading: Boolean,
    tileStatus: WorldMapTileStatus,
    isMiniMap: Boolean,
    isCompactPortrait: Boolean,
    showFloatingSearch: Boolean,
    hideLocation: Boolean,
    floatingSearchTopInset: Dp,
    floatingSearchEndInset: Dp,
    placeFloatingSearchAndHudSideBySide: Boolean,
    floatingSearchBarSlot: @Composable (Modifier) -> Unit,
    onSelectSearchResult: (MapBlockInfo) -> Unit,
    parsedLocalCoordinates: LocalCoordinates?,
    onJumpToCoordinates: (LocalCoordinates) -> Unit,
    explorationSummary: ExplorationProgressSummary,
    routeGuidance: RouteGuidance?,
    suppressExplorationOverlays: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val mapLook = LocalLinkpointLook.current
    with(uiState) {
        val gridHudChip: @Composable (Modifier) -> Unit = { chipModifier ->
            ThemedViewportOverlay(
                modifier = chipModifier.testTag("map_grid_hud"),
                shape = mapLook.cardShape,
                containerColor = cs.hudOverlaySurface(mapLook),
            ) {
                val innerCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier.padding(
                        horizontal = LocalLinkpointDensity.current.listSpacing,
                        vertical = LocalLinkpointDensity.current.compactSpacing,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.world_map_hud_coords,
                            floor(viewport.centerGridX).toInt(),
                            floor(viewport.centerGridY).toInt(),
                            worldZoomLevel,
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = innerCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (mapBlocksLoading) {
                        CrystalLoader(
                            size = 18.dp,
                            variant = CrystalLoaderVariant.Inline,
                            bounded = false,
                        )
                    }
                }
            }
        }

        if (isMiniMap) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .padding(
                        top = if (isCompactPortrait && showFloatingSearch) floatingSearchTopInset else LocalLinkpointDensity.current.listSpacing,
                        start = if (isCompactPortrait && showFloatingSearch) LocalLinkpointDensity.current.textButtonHorizontalPadding else LocalLinkpointDensity.current.listSpacing,
                        end = floatingSearchEndInset,
                    ),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                horizontalAlignment = Alignment.Start,
            ) {
                if (isCompactPortrait && showFloatingSearch) {
                    floatingSearchBarSlot(Modifier.fillMaxWidth())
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
                MapMiniReadout(
                    regionName = r.name,
                    agentPositionFlow = host.session.agentPosition,
                    headingDegreesFlow = host.session.headingDegrees,
                    drawDistanceMetersFlow = host.drawDistanceMeters,
                    hideLocation = hideLocation,
                    showFooter = false,
                    containerColor = cs.hudOverlaySurface(mapLook),
                    modifier = Modifier.widthIn(max = 260.dp),
                )
            }
            WorldMapMiniStatusChip(
                drawDistanceMetersFlow = host.drawDistanceMeters,
                nearbyFlow = host.visibleNearby,
                tileStatus = tileStatus,
                routeGuidance = routeGuidance,
                suppressExplorationOverlays = suppressExplorationOverlays,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(LocalLinkpointDensity.current.listSpacing),
            )
        } else {
            val showCompactFloatingSearch = isCompactPortrait && showFloatingSearch
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .then(
                        if (showCompactFloatingSearch) {
                            Modifier
                                .fillMaxWidth()
                                .padding(
                                    top = floatingSearchTopInset,
                                    start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                    end = floatingSearchEndInset,
                                )
                        } else {
                            Modifier.padding(LocalLinkpointDensity.current.listSpacing)
                        },
                    ),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                horizontalAlignment = Alignment.Start,
            ) {
                if (showCompactFloatingSearch && placeFloatingSearchAndHudSideBySide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        floatingSearchBarSlot(Modifier.weight(1f))
                        gridHudChip(Modifier)
                    }
                } else {
                    if (showCompactFloatingSearch) {
                        floatingSearchBarSlot(Modifier.fillMaxWidth())
                    }
                    gridHudChip(Modifier)
                }
                WorldMapTileStatusPill(
                    status = tileStatus,
                    zoomLevel = worldZoomLevel,
                )
                if (!suppressExplorationOverlays && routeGuidance != null) {
                    val currentContinent = ExplorationContinents.continentFor(r.gridX, r.gridY)
                    val passportPct = currentContinent?.let { explorationSummary.progressFor(it)?.percent }
                    WorldMapRouteGuidancePill(
                        guidance = routeGuidance,
                        passportBadgePercent = passportPct,
                        onOpenPassport = { showPassportSheet = true },
                        modifier = if (showCompactFloatingSearch) Modifier else Modifier.widthIn(max = 360.dp),
                    )
                }
                if (showCompactFloatingSearch) {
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
            }
        }
    }
}

@Composable
private fun WorldMapCanvasSheetsHost(
    host: ViewerHost,
    uiState: MapUiState,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksLoading: Boolean,
    visibleBounds: GridBounds,
    tileSpan: Int,
    updateOverlayLayers: ((WorldMapOverlayLayers) -> WorldMapOverlayLayers) -> Unit,
    onJumpGridXInputChange: (String) -> Unit,
    onJumpGridYInputChange: (String) -> Unit,
    onDestinationChange: (String) -> Unit,
    explorationSummary: ExplorationProgressSummary,
    recentVisitedTrail: List<VisitedRegionRecord>,
    suppressExplorationOverlays: Boolean,
    selectedPhotoMemoryPin: WorldMapPhotoMemoryPin?,
    onSelectedPhotoMemoryPinChange: (WorldMapPhotoMemoryPin?) -> Unit,
    activeAccountScope: String,
    mapDisconnectedMsg: String,
    mapContext: android.content.Context,
    mapClipboard: androidx.compose.ui.platform.Clipboard,
    mapScope: kotlinx.coroutines.CoroutineScope,
    snack: SnackbarHostState,
) {
    with(uiState) {
        if (showMapControlsSheet) {
            WorldMapControlsSheet(
                mapBlocksLoading = mapBlocksLoading,
                onRefresh = {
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
                onJumpToGrid = {
                    onJumpGridXInputChange(floor(viewport.centerGridX).toInt().toString())
                    onJumpGridYInputChange(floor(viewport.centerGridY).toInt().toString())
                    showMapControlsSheet = false
                    showJumpGridDialog = true
                },
                onOpenLegend = {
                    showMapControlsSheet = false
                    showLegendSheet = true
                },
                onOpenPassport = if (!suppressExplorationOverlays) {
                    {
                        showMapControlsSheet = false
                        showPassportSheet = true
                    }
                } else {
                    null
                },
                onPanWest = { viewport = viewport.panByRegions(-tileSpan.toFloat(), 0f) },
                onPanNorth = { viewport = viewport.panByRegions(0f, tileSpan.toFloat()) },
                onPanSouth = { viewport = viewport.panByRegions(0f, -tileSpan.toFloat()) },
                onPanEast = { viewport = viewport.panByRegions(tileSpan.toFloat(), 0f) },
                onDismiss = { showMapControlsSheet = false },
            )
        }

        if (showLegendSheet) {
            WorldMapLegendSheet(
                layers = overlayLayers,
                onUpdateLayers = updateOverlayLayers,
                onReset = { updateOverlayLayers { WorldMapOverlayLayers.DEFAULT } },
                onDismiss = { showLegendSheet = false },
            )
        }
        if (showPassportSheet && !suppressExplorationOverlays) {
            ExplorationPassportSheet(
                summary = explorationSummary,
                recentTrail = recentVisitedTrail,
                onSelectRegion = { record ->
                    viewport = viewport.copy(
                        centerGridX = record.gridX + 0.5f,
                        centerGridY = record.gridY + 0.5f,
                    )
                    val block = mapBlocks[record.gridKey]
                    selectedTarget = MapTapResult.OnlineRegion(
                        gridX = record.gridX,
                        gridY = record.gridY,
                        localX = 128f,
                        localY = 128f,
                        regionName = block?.name?.takeIf { it.isNotBlank() } ?: record.regionName,
                        access = block?.access,
                        regionHandle = record.regionHandle,
                    )
                    onDestinationChange("${record.regionName}/128/128/25")
                    showPassportSheet = false
                },
                onDismiss = { showPassportSheet = false },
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
                        rejectedMessage = mapContext.getString(FeatureWorldToolsR.string.world_map_photo_memory_teleport_rejected),
                        scope = mapScope,
                        snack = snack,
                        onTeleportStarted = { onSelectedPhotoMemoryPinChange(null) },
                    )
                },
                onCopySlurl = { slurl ->
                    copyPhotoMemorySlurl(
                        slurl = slurl,
                        clipLabel = mapContext.getString(FeatureWorldToolsR.string.world_map_photo_memory_slurl_label),
                        copiedMessage = mapContext.getString(FeatureWorldToolsR.string.world_map_copied_slurl, slurl),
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
                        onSelectedPhotoMemoryPinChange(if (remaining.isEmpty()) null else pin.copy(entries = remaining))
                    }
                },
                onDismiss = { onSelectedPhotoMemoryPinChange(null) },
            )
        }
    }
}

fun selectWorldMapPoint(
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
fun WorldMapReticleOverlay(
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val reticleCd = stringResource(FeatureWorldToolsR.string.world_map_reticle_cd)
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
private fun WorldMapCanvasPinsOverlay(
    effectiveViewport: WorldMapViewport,
    canvasSize: IntSize,
    trackedFriend: TrackedFriendLocation?,
    displayLandmarks: List<ResolvedLandmark>,
    visibleBounds: GridBounds,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    selectedTarget: MapTapResult.OnlineRegion?,
    onSelectTarget: (MapTapResult.OnlineRegion) -> Unit,
    onDestinationChange: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val mapLook = LocalLinkpointLook.current

    PhysicalCanvasOverlayBox(modifier = Modifier.fillMaxSize()) {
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
                    .absoluteOffset { IntOffset((beaconPt.x - 40f).roundToInt(), (beaconPt.y - 46f).roundToInt()) }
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
            val lmFallbackRegionName = stringResource(FeatureWorldToolsR.string.world_map_region_coords_fallback, lmGridX, lmGridY)
            ThemedClickableSurface(
                onClick = {
                    val blk = mapBlocks[lmGridX to lmGridY]
                    val regionName = lm.regionName?.takeIf { it.isNotBlank() }
                        ?: blk?.name?.takeIf { it.isNotBlank() }
                        ?: lmFallbackRegionName
                    val handle = lm.regionHandle ?: MapTiles.regionHandle(lmGridX, lmGridY)
                    onSelectTarget(
                        MapTapResult.OnlineRegion(
                            gridX = lmGridX,
                            gridY = lmGridY,
                            localX = lm.localX,
                            localY = lm.localY,
                            regionName = regionName,
                            access = blk?.access,
                            regionHandle = handle,
                        ),
                    )
                    onDestinationChange("$regionName/${lm.localX.toInt()}/${lm.localY.toInt()}/${lm.localZ.toInt()}")
                },
                shape = mapLook.badgeShape,
                color = if (lm.isFavorite) cs.tertiaryContainer else cs.secondaryContainer,
                contentColor = if (lm.isFavorite) cs.onTertiaryContainer else cs.onSecondaryContainer,
                borderColor = if (lm.isFavorite) cs.tertiary else cs.secondary,
                allowRuleBorderRouting = false,
                modifier = Modifier
                    .absoluteOffset { IntOffset((lmPt.x - 14f).roundToInt(), (lmPt.y - 14f).roundToInt()) }
                    .size(28.dp)
                    .testTag("map_landmark_pin_${lm.itemId}"),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (lm.isFavorite) LinkpointIcons.Action.Favorite else LinkpointIcons.World.LocationPlace,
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
                    .absoluteOffset { IntOffset((pinPt.x - 40f).roundToInt(), (pinPt.y - 46f).roundToInt()) }
                    .testTag("map_destination_pin"),
            ) {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = mapLook.chipShape,
                    containerColor = cs.surfaceContainerHigh,
                    borderColor = cs.primary,
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(
                        text = target.regionName,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.primary,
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
    }
}
