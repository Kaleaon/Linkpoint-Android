package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
import app.linkpoint.core.tools.LocalCoordinates
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.data.drawDistanceMeters
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.MovableFocusController
import app.linkpoint.viewer.ui.components.PipBoyMapTerrainScrimOverlay
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.pipBoyMapBackdropColor
import app.linkpoint.viewer.ui.components.pipBoyTacticalPanelFrame
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.roundToInt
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
        val mapDisconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
        var canvasDirectlyFocused by remember { mutableStateOf(false) }
        var mapNavigationActive by remember { mutableStateOf(false) }
        val currentRegionLabel = r.name?.trim()?.takeIf { it.isNotEmpty() } ?: "${r.gridX}, ${r.gridY}"
        val zoomPercent = MapScreenAccessibility.formatWorldMapZoomPercent(effectiveViewport.tileSizePx)
        val worldMapCanvasCd = stringResource(UiComponentsR.string.world_map_canvas_cd)
        val baseCanvasState = stringResource(
            UiComponentsR.string.world_map_canvas_state,
            currentRegionLabel,
            zoomPercent,
        )
        val worldMapCanvasState = if (mapNavigationActive) {
            stringResource(UiComponentsR.string.world_map_navigation_mode_active_state, baseCanvasState)
        } else {
            baseCanvasState
        }
        val panNorthLabel = stringResource(UiComponentsR.string.world_map_action_pan_north)
        val panSouthLabel = stringResource(UiComponentsR.string.world_map_action_pan_south)
        val panEastLabel = stringResource(UiComponentsR.string.world_map_action_pan_east)
        val panWestLabel = stringResource(UiComponentsR.string.world_map_action_pan_west)
        val zoomInLabel = stringResource(UiComponentsR.string.world_map_action_zoom_in)
        val zoomOutLabel = stringResource(UiComponentsR.string.world_map_action_zoom_out)
        val recenterLabel = stringResource(UiComponentsR.string.world_map_action_recenter)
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
            resolvePipBoyTacticalAccentColor(
                accentColor = cs.primary,
                surfaceBackground = cs.background,
                highContrast = mapLook.highContrast,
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
                val lmFallbackRegionName = stringResource(UiComponentsR.string.world_map_region_coords_fallback, lmGridX, lmGridY)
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
                    allowRuleBorderRouting = false,
                    modifier = Modifier
                        .offset { IntOffset((lmPt.x - 14f).roundToInt(), (lmPt.y - 14f).roundToInt()) }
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
                        .offset { IntOffset((pinPt.x - 40f).roundToInt(), (pinPt.y - 46f).roundToInt()) }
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

            // 2.5. Floating Top-Left Search Overlay (compact portrait) + compact Grid Coordinate Readout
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
                                UiComponentsR.string.world_map_hud_coords,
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
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(LocalLinkpointDensity.current.listSpacing),
                )
            } else if (isCompactPortrait && showFloatingSearch) {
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
                            rejectedMessage = mapContext.getString(UiComponentsR.string.world_map_photo_memory_teleport_rejected),
                            scope = mapScope,
                            snack = snack,
                            onTeleportStarted = { selectedPhotoMemoryPin = null },
                        )
                    },
                    onCopySlurl = { slurl ->
                        copyPhotoMemorySlurl(
                            slurl = slurl,
                            clipLabel = mapContext.getString(UiComponentsR.string.world_map_photo_memory_slurl_label),
                            copiedMessage = mapContext.getString(UiComponentsR.string.world_map_copied_slurl, slurl),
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

            if (mapNavigationActive) {
                WorldMapReticleOverlay(modifier = Modifier.align(Alignment.Center))
            }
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
    val reticleCd = stringResource(UiComponentsR.string.world_map_reticle_cd)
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
fun WorldMapFloatingSearchBar(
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
        stringResource(UiComponentsR.string.world_map_destination_invalid)
    } else {
        null
    }
    val canInvokeFind = (isConnected || parsedLocalCoordinates != null) && destination.isNotBlank() && !isSearching
    ThemedViewportOverlay(
        shape = look.panelShape,
        containerColor = cs.hudOverlaySurface(look),
        modifier = modifier
            .fillMaxWidth()
            .testTag("map_floating_search_bar"),
    ) {
        val innerCs = MaterialTheme.colorScheme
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
                accessibilityLabel = stringResource(UiComponentsR.string.world_map_teleport_to_region_or_slurl),
                placeholder = {
                    Text(
                        text = stringResource(UiComponentsR.string.world_map_teleport_to_region_or_slurl),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingIcon = if (destination.isNotEmpty()) {
                    { WorldMapSearchClearButton(onClear = { onDestinationChange("") }) }
                } else {
                    null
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
                    contentDescription = stringResource(UiComponentsR.string.world_map_find),
                    tint = if (canInvokeFind) {
                        innerCs.primary
                    } else {
                        innerCs.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
fun WorldMapFloatingSearchResultsOverlay(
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
            ThemedViewportOverlay(
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("map_search_results_list"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .adaptiveViewportMaxHeight(
                            viewportFraction = 0.30f,
                            fallbackMaxHeight = 180.dp,
                        )
                        .compactChromeAdaptiveVerticalScroll()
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
            ThemedViewportOverlay(
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("map_search_loading"),
            ) {
                val innerCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    SkeletonCardList(
                        count = 2,
                        contentDescription = stringResource(UiComponentsR.string.world_map_searching_regions),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(UiComponentsR.string.world_map_searching_regions),
                        style = MaterialTheme.typography.labelSmall,
                        color = innerCs.onSurfaceVariant,
                    )
                }
            }
        }

        searchError != null -> {
            ThemedViewportOverlay(
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                borderColor = cs.error,
                modifier = modifier.fillMaxWidth(),
            ) {
                ThemedInlineStatusBanner(
                    message = searchError,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.labelSmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("map_search_error"),
                )
            }
        }

        lastSearchQuery != null -> {
            ThemedViewportOverlay(
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                modifier = modifier.fillMaxWidth(),
            ) {
                val innerCs = MaterialTheme.colorScheme
                Text(
                    text = stringResource(UiComponentsR.string.world_map_no_regions_found, lastSearchQuery),
                    style = MaterialTheme.typography.labelSmall,
                    color = innerCs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("map_search_no_results"),
                )
            }
        }
    }
}

@Composable
fun WorldMapAdaptiveZoomStack(
    layout: MapScreenAccessibility.MapZoomStackLayout,
    modifier: Modifier = Modifier,
    showControlsSheet: Boolean = false,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onRecenter: () -> Unit,
    onOpenControls: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val zoomInButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onZoomIn,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_zoom_in"),
        ) {
            Icon(LinkpointIcons.Action.Add, contentDescription = stringResource(UiComponentsR.string.world_map_action_zoom_in))
        }
    }
    val zoomOutButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onZoomOut,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_zoom_out"),
        ) {
            Icon(LinkpointIcons.Action.Decrease, contentDescription = stringResource(UiComponentsR.string.world_map_action_zoom_out))
        }
    }
    val recenterButton: @Composable () -> Unit = {
        val innerCs = MaterialTheme.colorScheme
        ThemedIconButton(
            onClick = onRecenter,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_recenter"),
        ) {
            Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = stringResource(UiComponentsR.string.world_map_recenter_cd), tint = innerCs.primary)
        }
    }
    val controlsButton: @Composable () -> Unit = {
        val innerCs = MaterialTheme.colorScheme
        ThemedIconButton(
            onClick = onOpenControls,
            checked = showControlsSheet,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_controls_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.SlidersHorizontal,
                contentDescription = stringResource(UiComponentsR.string.world_map_controls_button_cd),
                tint = if (showControlsSheet) innerCs.primary else innerCs.onSurface,
            )
        }
    }

    val look = LocalLinkpointLook.current
    ThemedViewportOverlay(
        modifier = modifier.testTag("map_zoom_stack"),
        shape = look.panelShape,
        containerColor = cs.hudOverlaySurface(look),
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
                    controlsButton()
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
                        controlsButton()
                    }
                }
            }

            MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    zoomInButton()
                    zoomOutButton()
                    recenterButton()
                    controlsButton()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorldMapControlsSheet(
    mapBlocksLoading: Boolean,
    onRefresh: () -> Unit,
    onJumpToGrid: () -> Unit,
    onOpenLegend: () -> Unit,
    onPanWest: () -> Unit,
    onPanNorth: () -> Unit,
    onPanSouth: () -> Unit,
    onPanEast: () -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
        paneTitleText = stringResource(UiComponentsR.string.world_map_controls_title),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.listSpacing)
                .padding(bottom = density.sectionSpacing)
                .testTag("map_controls_sheet"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(UiComponentsR.string.world_map_controls_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = contentCs.onSurface,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                ThemedButton(
                    onClick = onRefresh,
                    enabled = !mapBlocksLoading,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("map_refresh_blocks_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(density.compactSpacing))
                    Text(stringResource(UiComponentsR.string.world_map_refresh))
                }
                ThemedButton(
                    onClick = onJumpToGrid,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("map_jump_grid_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.Compass,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(density.compactSpacing))
                    Text(stringResource(UiComponentsR.string.world_map_jump_dialog_title))
                }
                ThemedButton(
                    onClick = onOpenLegend,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("map_legend_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Layout.Layers,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(density.compactSpacing))
                    Text(stringResource(UiComponentsR.string.world_map_legend_title))
                }
            }
            ThemedHorizontalDivider()
            Text(
                text = stringResource(UiComponentsR.string.enum_movement_control_style_dpad),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurfaceVariant,
            )
            WorldMapDirectionalPanBar(
                onPanWest = onPanWest,
                onPanNorth = onPanNorth,
                onPanSouth = onPanSouth,
                onPanEast = onPanEast,
            )
        }
    }
}

@Composable
fun WorldMapDirectionalPanBar(
    onPanWest: () -> Unit,
    onPanNorth: () -> Unit,
    onPanSouth: () -> Unit,
    onPanEast: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedViewportOverlay(
        modifier = modifier.testTag("map_pan_bar"),
        shape = look.tileShape,
        containerColor = cs.hudOverlaySurface(look),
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
                Icon(LinkpointIcons.Nav.ChevronLeft, contentDescription = stringResource(UiComponentsR.string.world_map_pan_west_cd))
            }
            ThemedIconButton(
                onClick = onPanNorth,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_north"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronUp, contentDescription = stringResource(UiComponentsR.string.world_map_pan_north_cd))
            }
            ThemedIconButton(
                onClick = onPanSouth,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_south"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronDown, contentDescription = stringResource(UiComponentsR.string.world_map_pan_south_cd))
            }
            ThemedIconButton(
                onClick = onPanEast,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_east"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronRight, contentDescription = stringResource(UiComponentsR.string.world_map_pan_east_cd))
            }
        }
    }
}

private val MAP_DESTINATION_BAR_SINGLE_ROW_MIN_WIDTH = 420.dp
private const val MAP_DESTINATION_BAR_STACK_FONT_SCALE = 1.3f

fun shouldStackMapDestinationBar(
    maxWidth: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = maxWidth < MAP_DESTINATION_BAR_SINGLE_ROW_MIN_WIDTH ||
    effectiveFontScale(fontScale, largeTypeEnabled) >= MAP_DESTINATION_BAR_STACK_FONT_SCALE

@Composable
fun MapDestinationBar(
    destination: String,
    onDestinationChange: (String) -> Unit,
    parsedDestination: SlurlDestination?,
    destinationError: String?,
    isConnected: Boolean,
    isSearching: Boolean,
    modifier: Modifier = Modifier,
    onCopySlurl: (() -> Unit)? = null,
    onFind: () -> Unit,
    onTeleport: () -> Unit,
    inputModifier: Modifier = Modifier,
    parsedLocalCoordinates: LocalCoordinates? = null,
) {
    val fontScale = currentEffectiveFontScale()
    val destinationFocusController = remember { MovableFocusController(null) }
    val destinationField = rememberMovableSlot(focusController = destinationFocusController) { fieldModifier ->
        ThemedTextField(
            value = destination,
            onValueChange = onDestinationChange,
            modifier = fieldModifier
                .then(inputModifier)
                .linkpointFieldError(destinationError)
                .testTag("map_destination_input"),
            label = { Text(stringResource(UiComponentsR.string.world_map_teleport_to_region_or_slurl)) },
            placeholder = { Text(stringResource(UiComponentsR.string.world_map_region_128_128_30_or)) },
            isError = destinationError != null,
            supportingText = if (destination.isNotBlank()) {
                {
                    Text(
                        text = parsedDestination?.let {
                            stringResource(UiComponentsR.string.world_map_destination_label, it.toDisplayLabel())
                        } ?: parsedLocalCoordinates?.let {
                            stringResource(UiComponentsR.string.world_map_jump_to_coordinates, it.x, it.y, it.z)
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
            trailingIcon = onCopySlurl?.let { copyAction ->
                {
                    ThemedIconButton(
                        onClick = copyAction,
                        modifier = Modifier.testTag("map_copy_slurl"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Copy,
                            contentDescription = stringResource(UiComponentsR.string.world_places_action_copy_slurl),
                            modifier = Modifier.size(18.dp),
                        )
                    }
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
        ) { Text(stringResource(UiComponentsR.string.world_map_find)) }
    }
    val goButton: @Composable () -> Unit = {
        ThemedButton(
            enabled = isConnected && destination.isNotBlank(),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("map_teleport_button"),
            onClick = onTeleport,
        ) { Text(stringResource(UiComponentsR.string.world_map_go)) }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val stackActions = shouldStackMapDestinationBar(
            maxWidth = maxWidth,
            fontScale = fontScale,
        )
        destinationFocusController.onTransitionKey(stackActions)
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

@Immutable
data class WorldMapTileSpec(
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
fun WorldMapTileLayer(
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
    showRegionLabels: Boolean = true,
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
                        showRegionLabels = showRegionLabels,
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

fun resolveWorldMapTileBorderWidth(
    look: ResolvedLook,
    isCurrent: Boolean,
): Dp = when {
    isCurrent -> look.emphasisBorderWidth(2.dp)
    look.usesWireframeHudChrome -> look.controlBorderWidth
    else -> 0.5.dp
}

@Composable
fun WorldMapTile(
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
    showRegionLabels: Boolean = true,
    onTileLoadStateChange: ((String, MapTileLoadState, Boolean) -> Unit)? = null,
    onTileDisposed: ((String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current
    val mapPalette = remember(lp, highContrast) { lp.mapCartographicPalette(highContrast = highContrast) }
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
        resolvedAccess = resolvedAccess,
        residentCount = block?.agents,
    )
    val isNamedOfflineRegion = !isOnline && resolvedAccess == 254 && !tileRegionName.isNullOrBlank()
    val targetGx = block?.x ?: if (isCurrent) regionGridX else gx
    val targetGy = block?.y ?: if (isCurrent) regionGridY else gy
    val fallbackTileRegionName = stringResource(UiComponentsR.string.world_map_region_coords_fallback, targetGx, targetGy)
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
    val tileSelectActionLabel = stringResource(UiComponentsR.string.world_map_select_region_center_teleport_action)
    val keyboardActivation = remember(gx, gy, isOnline) { MapTileKeyboardActivation() }

    Box(
        modifier = Modifier
            .offset { IntOffset(spec.topLeftX, spec.topLeftY) }
            .size(tileDp)
            .themedBorder(
                color = resolveWorldMapTileBorderColor(
                    look = look,
                    colorScheme = cs,
                    isCurrent = isCurrent,
                ),
                width = resolveWorldMapTileBorderWidth(look = look, isCurrent = isCurrent),
                shape = RectangleShape,
            )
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
            .semantics(mergeDescendants = true) {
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
        } else if (isNamedOfflineRegion) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(cs.surfaceContainerLow),
            )
        } else if (showRegionLabels && tileSizePx >= 96f && (gx + gy) % 2 == 0) {
            Text(
                text = stringResource(UiComponentsR.string.world_map_offline_water),
                style = MaterialTheme.typography.labelSmall,
                color = mapPalette.waterChromeAccent,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(mapPalette.water)
                    .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp),
            )
        }
        if (showRegionLabels) {
            WorldMapTileBadges(
                gx = gx,
                gy = gy,
                tileRegionName = tileRegionName,
                isOnline = isOnline,
                resolvedAccess = resolvedAccess,
                block = block,
                tileSizePx = tileSizePx,
                mapPalette = mapPalette,
            )
        }
    }
}
