package app.linkpoint.viewer.ui

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.MapItemInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.ContiguousRoute
import app.linkpoint.core.tools.ExplorationContinents
import app.linkpoint.core.tools.ExplorationProgressSummary
import app.linkpoint.core.tools.LocalCoordinates
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.VisitedRegionRecord
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.ui.components.PanelSpineContainer
import app.linkpoint.viewer.ui.components.SheetDragHandleStyle
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.ui.components.ThemedSheetDragHandle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.sheetDragHandleStyleFor
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun MapInspectorSheet(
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
    visitedRegions: Map<Pair<Int, Int>, VisitedRegionRecord> = emptyMap(),
    explorationSummary: ExplorationProgressSummary = ExplorationContinents.summarize(emptyMap()),
    activeRoute: ContiguousRoute? = null,
    suppressExplorationOverlays: Boolean = false,
    onPlanRoute: ((WorldMapSimInfoSnapshot) -> Unit)? = null,
    onClearRoute: (() -> Unit)? = null,
    onOpenPassport: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val mod = modifier
    with(uiState) {
        val sel = selectedTarget
        val selIsSameRegion = sel != null && sel.gridX == r.gridX && sel.gridY == r.gridY
        val selBlock = sel?.let { mapBlocks[it.gridX to it.gridY] }
        val selBlockWaterHeight = selBlock?.waterHeight
        val defaultSelectedZ = remember(sel, selIsSameRegion, selBlockWaterHeight) {
            if (sel != null) {
                MapScreenAccessibility.resolveLandingAltitude(
                    isSameRegion = selIsSameRegion,
                    agentZ = snapshotAgentZ(host),
                    targetWaterHeight = selBlockWaterHeight,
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
        val sheetLabel = stringResource(FeatureWorldToolsR.string.world_map_tab_sim_info)
        val inspectorScrollState = rememberScrollState()
        val panelStyle = panelChromeStyle(
            pack = layout,
            accentColor = cs.primary,
            colorScheme = cs,
            typography = MaterialTheme.typography,
            extra = LocalLinkpoint.current,
            resolvedLook = LocalLinkpointLook.current,
            glassEnabled = LocalGlassEffectsEnabled.current,
        )

        ThemedDockedSheetSurface(
            modifier = mod,
            accentColor = cs.primary,
            paneTitleText = sheetLabel,
            showDragHandle = !isCompactPortrait,
            applyNavigationBarsPadding = false,
            applyImePadding = false,
            dragHandle = if (isCompactPortrait) {
                { handleStyle, handleColor ->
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
                        modifier = Modifier.padding(
                            horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                        ),
                        dragHandleStyle = handleStyle,
                        dragHandleColor = handleColor,
                    )
                }
            } else {
                null
            },
        ) {
            if (!isCompactPortrait || isExpanded) {
                PanelSpineContainer(
                    spine = panelStyle.spine,
                    accentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                ) { spineContentModifier ->
                    Column(
                        modifier = spineContentModifier
                            .fillMaxWidth()
                            .padding(
                                start = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                                end = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                                top = if (isCompactPortrait) 0.dp else LocalLinkpointDensity.current.rowVerticalPadding,
                                bottom = if (isCompactPortrait) {
                                    LocalLinkpointDensity.current.microSpacing
                                } else {
                                    LocalLinkpointDensity.current.rowVerticalPadding
                                },
                            ),
                        verticalArrangement = Arrangement.spacedBy(
                            if (isCompactPortrait) {
                                LocalLinkpointDensity.current.compactSpacing
                            } else {
                                LocalLinkpointDensity.current.listSpacing
                            },
                        ),
                    ) {
                        if (!isConnected) {
                            SimulatorReconnectingBanner(testTag = "map_reconnecting_banner")
                        }

                        val scrollModifier = if (isCompactPortrait && expandedMaxHeight != Dp.Unspecified) {
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = expandedMaxHeight)
                                .verticalScroll(inspectorScrollState)
                                .testTag("map_inspector_scroll")
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .verticalScroll(inspectorScrollState)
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
                                visitedRegions = visitedRegions,
                                explorationSummary = explorationSummary,
                                activeRoute = activeRoute,
                                suppressExplorationOverlays = suppressExplorationOverlays,
                                onPlanRoute = onPlanRoute,
                                onClearRoute = onClearRoute,
                                onOpenPassport = onOpenPassport,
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
}

@Composable
fun MapInspectorPeekHandle(
    headerTitle: String,
    selectedTarget: MapTapResult.OnlineRegion?,
    region: RegionInfo,
    agentPositionFlow: StateFlow<Vec3?>,
    resolvedX: Float,
    resolvedY: Float,
    resolvedZ: Float,
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    dragHandleStyle: SheetDragHandleStyle = sheetDragHandleStyleFor(LocalLinkpointLayout.current),
    dragHandleColor: Color = MaterialTheme.colorScheme.themedBorderTint(
        MaterialTheme.colorScheme.outline,
        alpha = 0.6f,
    ),
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val dragThresholdPx = with(density) { 24.dp.toPx() }
    var dragDeltaPx by remember { mutableFloatStateOf(0f) }
    val sheetLabel = stringResource(FeatureWorldToolsR.string.world_map_tab_sim_info)
    val toggleCd = if (isExpanded) {
        stringResource(FeatureWorldToolsR.string.settings_panel_collapse_cd, sheetLabel)
    } else {
        stringResource(FeatureWorldToolsR.string.settings_panel_expand_cd, sheetLabel)
    }
    val stateLabel = if (isExpanded) {
        stringResource(UiComponentsR.string.a11y_state_expanded)
    } else {
        stringResource(UiComponentsR.string.a11y_state_collapsed)
    }

    Column(
        modifier = modifier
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
            .themedAudioClickable(drawBorder = false, role = Role.Button) { onExpandedChange(!isExpanded) }
            .padding(vertical = LocalLinkpointDensity.current.microSpacing)
            .testTag("map_inspector_handle"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        ThemedSheetDragHandle(
            style = dragHandleStyle,
            color = dragHandleColor,
            secondaryColor = cs.secondary,
            applyDefaultPadding = false,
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
fun MapBookmarkDialog(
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
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val locationRestrictedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.world_map_bookmark_dialog_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("map_bookmark_dialog"),
        confirmButton = {
            ThemedButton(
                enabled = isConnected && !locationRestrictedByRlva,
                onClick = {
                    val pinned = bookmarkPinToFavorites
                    val cleanName = PlacesUiLogic.sanitizeLandmarkName(bookmarkNameInput).ifEmpty { null }
                    var id: java.util.UUID? = null
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                        ) {
                            id = host.session.createLandmarkHere(
                                customName = cleanName,
                                addToFavorites = pinned,
                            )
                        }
                    ) {
                        onDismiss()
                        scope.launch {
                            snack.showSnackbar(
                                when {
                                    id == null && host.rlvaEnabled.value && !host.session.rlva.canShowLocation() ->
                                        context.getString(UiComponentsR.string.core_notice_rlva_location_restricted)

                                    id == null -> context.getString(FeatureWorldToolsR.string.world_map_landmark_create_failed)

                                    pinned -> context.getString(FeatureWorldToolsR.string.world_map_landmark_saved_pinned)

                                    else -> context.getString(FeatureWorldToolsR.string.world_map_landmark_created_inventory)
                                },
                            )
                        }
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_bookmark_save_button"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_map_bookmark_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(UiComponentsR.string.action_cancel))
            }
        },
    ) {
        ThemedTextField(
            value = bookmarkNameInput,
            onValueChange = { onBookmarkNameInputChange(it.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH)) },
            label = { Text(stringResource(FeatureWorldToolsR.string.world_map_bookmark_name_label)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("map_bookmark_name_input"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureWorldToolsR.string.world_map_bookmark_pin_to_favorites),
            checked = bookmarkPinToFavorites,
            onCheckedChange = { onBookmarkPinToFavoritesChange(it) },
            modifier = Modifier.testTag("map_bookmark_pin_switch"),
        )
        if (locationRestrictedByRlva) {
            Text(
                text = stringResource(UiComponentsR.string.core_notice_rlva_location_restricted),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("map_bookmark_rlva_restricted_note"),
            )
        }
    }
}

@Composable
fun MapSlurlQrSheet(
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
    FeatureWorldToolsHostBridge.modals.QrPairingSheet(
        title = stringResource(FeatureWorldToolsR.string.qr_sheet_title_slurl),
        qrPayload = canonicalSlurl,
        summaryRows = listOfNotNull(
            stringResource(FeatureWorldToolsR.string.qr_summary_destination) to "$qrRegion ($qrX, $qrY, $qrZ)",
            canonicalSlurl?.let { stringResource(FeatureWorldToolsR.string.qr_summary_slurl) to it },
        ),
        isSensitive = false,
        copyActionLabel = stringResource(FeatureWorldToolsR.string.qr_copy_slurl),
        onCopyClick = {
            canonicalSlurl?.let(onCopySlurl)
        },
        onDismiss = onDismiss,
        onScanQrClick = onScanQrClick,
    )
}
