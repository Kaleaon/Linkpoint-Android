package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopTourShareCodec
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.HopItineraryController
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveActionBarDefaults
import app.linkpoint.viewer.ui.components.AdaptiveActionItem
import app.linkpoint.viewer.ui.components.AdaptiveComposerInputBar
import app.linkpoint.viewer.ui.components.COMPACT_CHROME_MIN_BODY_HEIGHT_DP
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal fun shouldUseCompactQuickTeleportIconButton(
    isCompactBar: Boolean,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = isCompactBar &&
    effectiveFontScale(fontScale, largeTypeEnabled) >= AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD

/**
 * Unified Places drawer providing one-tap access to Favorites (`typeDefault == 23`),
 * Landmarks (`typeDefault == 3`), recent teleport History (`recentTeleportLocations`),
 * and the grid Destinations WebView.
 *
 * When [embeddedInSheet] is true (hosted inside `WorldScreen`'s non-modal `world_docked_tool_host`),
 * renders directly via [ThemedToolPanel] with a [ThemedToolPanelCollapseButton] and zero scrim.
 * Otherwise falls back to a standalone [AccessibleModalOverlayHost] overlay for non-World tabs.
 */
@Composable
fun PlacesDrawer(
    host: ViewerHost,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
    onDestinationsExpandedChanged: ((Boolean) -> Unit)? = null,
    performQuickTeleport: suspend (String, Float, Float, Float) -> Unit = { region, x, y, z ->
        host.session.teleport(region, x, y, z)
    },
) {
    LocalRecompositionObserver.current?.invoke("PlacesDrawer")
    val snapshot = rememberPlacesDrawerSnapshot(
        host = host,
        collapsedOverride = collapsedOverride,
        onToggleCollapsedOverride = onToggleCollapsedOverride,
        onDestinationsExpandedChanged = onDestinationsExpandedChanged,
    )
    val state = snapshot.state
    val placesPanelFocusController = rememberMovableFocusController(embeddedInSheet)
    val currentPlacesPanelContent = rememberUpdatedState<
        @Composable (
            onCloseAction: () -> Unit,
            panelModifier: Modifier,
            showCollapseToggle: Boolean,
            panelFillHeight: Boolean,
        ) -> Unit,
        > { onCloseAction, panelModifier, showCollapseToggle, panelFillHeight ->
        PlacesDrawerPanelHost(
            snapshot = snapshot,
            onCloseAction = onCloseAction,
            onDismiss = onDismiss,
            panelModifier = panelModifier.movableFocusPreserving(placesPanelFocusController),
            showCollapseToggle = showCollapseToggle,
            panelFillHeight = panelFillHeight,
            performQuickTeleport = performQuickTeleport,
        )
    }
    val placesPanelContent = remember {
        movableContentOf<() -> Unit, Modifier, Boolean, Boolean> {
                onCloseAction,
                panelModifier,
                showCollapseToggle,
                panelFillHeight,
            ->
            currentPlacesPanelContent.value(
                onCloseAction,
                panelModifier,
                showCollapseToggle,
                panelFillHeight,
            )
        }
    }

    if (embeddedInSheet) {
        PlacesDrawerEmbeddedPanel(
            isFullWidth = snapshot.isFullWidth,
            isWideTileViewActive = snapshot.isWideTileViewActive,
            modifier = modifier,
        ) { embeddedModifier ->
            placesPanelContent(
                onDismiss,
                embeddedModifier,
                true,
                !snapshot.collapsed,
            )
        }
    } else {
        PlacesDrawerModalOverlay(
            placesTitle = snapshot.strings.placesTitle,
            isFullWidth = snapshot.isFullWidth,
            maxWidth = snapshot.drawerMaxWidth,
            onDismiss = onDismiss,
            modifier = modifier,
        ) { dismissOverlay ->
            placesPanelContent(
                dismissOverlay,
                Modifier.fillMaxSize(),
                false,
                true,
            )
        }
    }

    PlacesDrawerDialogsHost(
        host = host,
        landmarkTree = snapshot.landmarkTree,
        isConnected = snapshot.isConnected,
        hasTrashFolder = snapshot.hasTrashFolder,
        landmarkDialogs = state.landmarkDialogs,
        showCreateFolderDialog = state.showCreateFolderDialog,
        newFolderNameInput = state.newFolderNameInput,
        newFolderParentId = state.newFolderParentId,
        landmarkToMove = state.landmarkToMove,
        disconnectedMsg = snapshot.strings.disconnectedMsg,
        onNewFolderNameChange = { state.newFolderNameInput = it },
        onNewFolderParentChange = { state.newFolderParentId = it },
        onDismissCreateFolder = { state.showCreateFolderDialog = false },
        onDismissMoveLandmark = { state.landmarkToMove = null },
        onFolderExpanded = { folderId ->
            state.expandedLandmarkFolderIds = state.expandedLandmarkFolderIds + folderId
        },
        onStatus = state::setStatus,
    )
}

@Composable
private fun PlacesDrawerPanelHost(
    snapshot: PlacesDrawerSnapshot,
    onCloseAction: () -> Unit,
    onDismiss: () -> Unit,
    panelModifier: Modifier,
    showCollapseToggle: Boolean,
    panelFillHeight: Boolean,
    performQuickTeleport: suspend (String, Float, Float, Float) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val state = snapshot.state
    val host = state.host
    val strings = snapshot.strings

    ThemedToolPanel(
        title = strings.placesTitle,
        subtitle = "${snapshot.favorites.size} ${stringResource(R.string.world_places_tab_favorites)} · ${snapshot.allLandmarks.size} ${stringResource(R.string.world_places_tab_landmarks)}",
        accentColor = cs.primary,
        onClose = onCloseAction,
        closeTestTag = "places_drawer_close",
        compactBodyHeaderReserve = 220.dp,
        closeContentDescription = stringResource(R.string.world_places_close_cd),
        playCloseSound = false,
        showBody = if (showCollapseToggle) !snapshot.collapsed else true,
        headerActions = {
            PlacesPanelHeaderActions(
                currentRegion = snapshot.currentRegion,
                canSaveHere = snapshot.canSaveHere,
                isConnected = snapshot.isConnected,
                showCollapseToggle = showCollapseToggle,
                collapsed = snapshot.collapsed,
                hideLocation = snapshot.hideLocation,
                onCreateLandmarkHere = {
                    state.openCreateLandmarkDialog(pinDefault = state.selectedTab == PlacesTab.FAVORITES)
                },
                onShareCurrentQr = { regionName ->
                    if (snapshot.hideLocation) return@PlacesPanelHeaderActions
                    val currentPos = host.session.agentPosition.value
                    val sx = currentPos?.x?.toInt() ?: 128
                    val sy = currentPos?.y?.toInt() ?: 128
                    val sz = currentPos?.z?.toInt() ?: 30
                    val slurl = PairingPayloadCodec.encodeSlurl(regionName, sx, sy, sz)
                    if (slurl != null) {
                        state.landmarkDialogs.qrLocationToShare = "$regionName ($sx, $sy, $sz)" to slurl
                    }
                },
                onToggleCollapsed = snapshot.toggleCollapsed,
            )
        },
        scrollableBody = false,
        compactHeightScrollAdaptive = true,
        compactMinBodyHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP +
            if (rememberIsCompactViewport()) 460.dp else 160.dp,
        embeddedInSheet = true,
        fillHeight = panelFillHeight,
        widthPolicy = snapshot.placesWidthPolicy,
        bodyPaddingOverride = if (snapshot.isCompactHeight) {
            PaddingValues(
                horizontal = density.controlHorizontalPadding,
                vertical = density.compactSpacing,
            )
        } else {
            null
        },
        bodySpacingOverride = if (snapshot.isCompactHeight) density.microSpacing else null,
        stargateChevronIndex = snapshot.effectiveTab.ordinal,
        stargateChevronTestTag = "places_drawer_stargate_chevron_accent",
        modifier = panelModifier,
    ) {
        val placesQuickHeaderContent: @Composable () -> Unit = {
            PlacesQuickHeaderContent(
                host = host,
                isCompactHeight = snapshot.isCompactHeight,
                isConnected = snapshot.isConnected,
                statusMessage = state.statusMessage,
                statusIsError = state.statusIsError,
                currentRegion = snapshot.currentRegion,
                hideLocation = snapshot.hideLocation,
                canTeleportHome = snapshot.canTeleportHome,
                canSetHome = snapshot.canSetHome,
                canLocationTeleport = snapshot.canLocationTeleport,
                teleportHistory = snapshot.teleportHistory,
                slurlInput = state.slurlInput,
                slurlError = state.slurlError,
                slurlFocusRequester = state.slurlFocusRequester,
                disconnectedMsg = strings.disconnectedMsg,
                homeSetSuccessMsg = strings.homeSetSuccessMsg,
                homeSetFailedMsg = strings.homeSetFailedMsg,
                invalidSlurlMsg = strings.invalidSlurlMsg,
                activeGridScope = snapshot.activeGridScope,
                defaultTourName = strings.defaultTourName,
                addedToTourTemplate = strings.addedToTourTemplate,
                onSlurlInputChange = {
                    state.slurlInput = it
                    state.slurlError = null
                    state.statusMessage = null
                },
                onSlurlErrorChange = { state.slurlError = it },
                onStatus = state::setStatus,
                onDismiss = onDismiss,
                performQuickTeleport = performQuickTeleport,
            )
        }

        // Horizontally scrollable tab selector (48.dp minimum touch target, unclipped labels)
        PlacesTabStrip(
            effectiveTab = snapshot.effectiveTab,
            onSelectTab = state::selectTab,
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        PlacesDrawerTabBody(
            snapshot = snapshot,
            onDismiss = onDismiss,
            placesQuickHeaderContent = placesQuickHeaderContent,
        )
    }
}

@Composable
private fun ColumnScope.PlacesDrawerTabBody(
    snapshot: PlacesDrawerSnapshot,
    onDismiss: () -> Unit,
    placesQuickHeaderContent: @Composable () -> Unit,
) {
    val state = snapshot.state
    val host = state.host
    val strings = snapshot.strings

    when (snapshot.effectiveTab) {
        PlacesTab.FAVORITES -> {
            PlacesFavoritesTabContent(
                host = host,
                placesSnapshot = snapshot.placesSnapshot,
                favorites = snapshot.favorites,
                resolvedLandmarks = snapshot.resolvedLandmarks,
                mapBlocks = snapshot.mapBlocks,
                mapBlocksFetchedAtMs = snapshot.mapBlocksFetchedAtMs,
                showFavoritesBar = snapshot.showFavoritesBar,
                favoritesReorderMode = state.favoritesReorderMode,
                onFavoritesReorderModeChange = { state.favoritesReorderMode = it },
                tileView = snapshot.placesTileView,
                onToggleTileView = snapshot.onTogglePlacesTileView,
                isConnected = snapshot.isConnected,
                landmarkTeleportAllowed = snapshot.landmarkTeleportAllowed,
                isMutatingLandmark = state.landmarkDialogs.isMutatingLandmark,
                hasDestinationFolders = snapshot.landmarkTree.destinationFolders.isNotEmpty(),
                disconnectedMsg = strings.disconnectedMsg,
                onStatusError = { msg -> state.setStatus(isError = true, message = msg) },
                onDismiss = onDismiss,
                onCopySlurl = state::copyLandmarkSlurl,
                onShareSlurl = state::shareLandmarkSlurl,
                onPreviewOnMap = state::previewLandmarkOnMap,
                onEdit = state::requestEditLandmark,
                onMove = state::requestMoveLandmark,
                onDelete = state::requestDeleteLandmark,
                headerContent = placesQuickHeaderContent,
                onAddToTour = state::addLandmarkToTour,
            )
        }

        PlacesTab.LANDMARKS -> {
            PlacesLandmarksTabContent(
                host = host,
                placesSnapshot = snapshot.placesSnapshot,
                favorites = snapshot.favorites,
                resolvedLandmarks = snapshot.resolvedLandmarks,
                mapBlocks = snapshot.mapBlocks,
                mapBlocksFetchedAtMs = snapshot.mapBlocksFetchedAtMs,
                landmarkTree = snapshot.landmarkTree,
                landmarkFilter = state.landmarkFilter,
                onLandmarkFilterChange = { state.landmarkFilter = it },
                filteredLandmarks = snapshot.filteredLandmarks,
                flattenedLandmarkRows = snapshot.flattenedLandmarkRows,
                expandedLandmarkFolderIds = state.expandedLandmarkFolderIds,
                onExpandedLandmarkFolderIdsChange = { state.expandedLandmarkFolderIds = it },
                otherFoldersExpanded = state.otherFoldersExpanded,
                onOtherFoldersExpandedChange = { state.otherFoldersExpanded = it },
                otherFoldersLabel = strings.otherFoldersLabel,
                tileView = snapshot.placesTileView,
                onToggleTileView = snapshot.onTogglePlacesTileView,
                isConnected = snapshot.isConnected,
                landmarkTeleportAllowed = snapshot.landmarkTeleportAllowed,
                isMutatingLandmark = state.landmarkDialogs.isMutatingLandmark,
                disconnectedMsg = strings.disconnectedMsg,
                onStatusError = { msg -> state.setStatus(isError = true, message = msg) },
                onRequestNewFolder = {
                    state.newFolderNameInput = ""
                    state.newFolderParentId = snapshot.landmarkTree.rootFolderId
                    state.showCreateFolderDialog = true
                },
                onRequestReorderFavorites = {
                    state.favoritesReorderMode = true
                    state.selectTab(PlacesTab.FAVORITES)
                },
                onDismiss = onDismiss,
                onCopySlurl = state::copyLandmarkSlurl,
                onShareSlurl = state::shareLandmarkSlurl,
                onPreviewOnMap = state::previewLandmarkOnMap,
                onEdit = state::requestEditLandmark,
                onMove = state::requestMoveLandmark,
                onDelete = state::requestDeleteLandmark,
                headerContent = placesQuickHeaderContent,
                onAddToTour = state::addLandmarkToTour,
            )
        }

        PlacesTab.HISTORY -> {
            PlacesHistoryTabContent(
                host = host,
                recentLocations = snapshot.recentLocations,
                mapBlocks = snapshot.mapBlocks,
                mapBlocksFetchedAtMs = snapshot.mapBlocksFetchedAtMs,
                historySearchQuery = state.historySearchQuery,
                onHistorySearchQueryChange = { state.historySearchQuery = it },
                historySections = snapshot.historySections,
                canLocationTeleport = snapshot.canLocationTeleport,
                canSaveHere = snapshot.canSaveHere,
                hideLocation = snapshot.hideLocation,
                onDismiss = onDismiss,
                onCopyHistorySlurl = state::copyHistorySlurl,
                onSaveHistoryAsLandmark = { entry ->
                    if (snapshot.hideLocation) return@PlacesHistoryTabContent
                    val sx = entry.x.toInt()
                    val sy = entry.y.toInt()
                    val sz = entry.z.toInt()
                    val label = "${entry.regionName} ($sx, $sy, $sz)"
                    state.openCreateLandmarkDialog(
                        pinDefault = false,
                        prefillName = label,
                        prefillDescription = label,
                    )
                },
                onShareHistoryQr = { label, slurl ->
                    if (snapshot.hideLocation) return@PlacesHistoryTabContent
                    state.landmarkDialogs.qrLocationToShare = label to slurl
                },
                headerContent = placesQuickHeaderContent,
                onAddHistoryToTour = state::addHistoryToTour,
            )
        }

        PlacesTab.DESTINATIONS -> {
            PlacesDestinationsTabContent(
                host = host,
                activeGrid = snapshot.activeGrid,
                destinationsUrl = snapshot.destinationsUrl.orEmpty(),
                destinationsExpanded = state.destinationsExpanded,
                onToggleDestinationsExpanded = { state.destinationsExpanded = !state.destinationsExpanded },
                destinationsReloadNonce = state.destinationsReloadNonce,
                onReloadDestinations = { state.destinationsReloadNonce++ },
                slurlFocusRequester = state.slurlFocusRequester,
                onDismiss = onDismiss,
                isCompactHeight = snapshot.isCompactHeight,
                headerContent = placesQuickHeaderContent,
            )
        }

        PlacesTab.ITINERARIES -> {
            val ctx = LocalContext.current
            val snack = LocalSnackbarHostState.current
            HopItineraryPanel(
                state = snapshot.hopItineraryState,
                canTeleport = snapshot.canLocationTeleport,
                onCreateItinerary = { name ->
                    val _ = host.hopItineraryController.createItinerary(name)
                },
                onRenameItinerary = host.hopItineraryController::renameItinerary,
                onMoveItinerary = host.hopItineraryController::moveItinerary,
                onDuplicateItinerary = { id ->
                    val _ = host.hopItineraryController.duplicateItinerary(id)
                },
                onDeleteItinerary = { itineraryId ->
                    if (snack != null) {
                        deleteHopItineraryWithUndo(
                            controller = host.hopItineraryController,
                            scope = host.scope,
                            context = ctx,
                            snack = snack,
                            itineraryId = itineraryId,
                        )
                    } else {
                        host.hopItineraryController.deleteItinerary(itineraryId)
                    }
                },
                onStartItinerary = host.hopItineraryController::startItinerary,
                onExitItinerary = host.hopItineraryController::exitActiveItinerary,
                onToggleStopVisited = host.hopItineraryController::toggleStopVisited,
                onMoveStop = host.hopItineraryController::moveStop,
                onRemoveStop = { itineraryId, stopId ->
                    if (snack != null) {
                        removeHopStopWithUndo(
                            controller = host.hopItineraryController,
                            scope = host.scope,
                            context = ctx,
                            snack = snack,
                            itineraryId = itineraryId,
                            stopId = stopId,
                        )
                    } else {
                        host.hopItineraryController.removeStop(itineraryId, stopId)
                    }
                },
                onTeleportToStop = { itineraryId, stopId ->
                    val launched = host.hopItineraryController.teleportToStop(itineraryId, stopId)
                    if (launched) {
                        onDismiss()
                    }
                },
                onImportTour = { decoded ->
                    val _ = host.hopItineraryController.importTour(decoded)
                },
                onStatusMessage = { msg, isErr -> state.setStatus(isError = isErr, message = msg) },
            )
        }

        PlacesTab.TRACKER -> {
            PlacesRegionTrackerTabContent(
                state = snapshot.regionTrackerState,
                isConnected = snapshot.isConnected,
                canTeleport = snapshot.canLocationTeleport,
                onVisibilityChanged = host.regionTrackerController::onTrackerVisibilityChanged,
                onRefreshNow = host.regionTrackerController::refreshNow,
                onSelectSortMode = host.regionTrackerController::setSortMode,
                onAddRegion = { regionName, customLabel ->
                    host.regionTrackerController.trackRegion(
                        regionName = regionName,
                        customLabel = customLabel,
                    )
                },
                onEditLabel = host.regionTrackerController::updateLabel,
                onRemoveRegion = host.regionTrackerController::removeRegion,
                onTeleportRegion = { item ->
                    host.teleportToLocation(item.entry.regionName)
                    onDismiss()
                },
                onOpenOnMap = { item ->
                    host.previewRegionOnMap(item.entry.regionName)
                    onDismiss()
                },
                onStatusMessage = { msg, isErr -> state.setStatus(isError = isErr, message = msg) },
            )
        }
    }
}

@Composable
private fun PlacesQuickHeaderContent(
    host: ViewerHost,
    isCompactHeight: Boolean,
    isConnected: Boolean,
    statusMessage: String?,
    statusIsError: Boolean,
    currentRegion: app.linkpoint.core.model.RegionInfo?,
    hideLocation: Boolean,
    canTeleportHome: Boolean,
    canSetHome: Boolean,
    canLocationTeleport: Boolean,
    teleportHistory: app.linkpoint.core.model.TeleportHistoryState,
    slurlInput: String,
    slurlError: String?,
    slurlFocusRequester: FocusRequester,
    disconnectedMsg: String,
    homeSetSuccessMsg: String,
    homeSetFailedMsg: String,
    invalidSlurlMsg: String,
    activeGridScope: String,
    defaultTourName: String,
    addedToTourTemplate: String,
    onSlurlInputChange: (String) -> Unit,
    onSlurlErrorChange: (String?) -> Unit,
    onStatus: (isError: Boolean, msg: String?) -> Unit,
    onDismiss: () -> Unit,
    performQuickTeleport: suspend (String, Float, Float, Float) -> Unit = { region, x, y, z ->
        host.session.teleport(region, x, y, z)
    },
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val density = LocalLinkpointDensity.current
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(
            if (isCompactHeight) density.compactSpacing else density.listSpacing,
        ),
    ) {
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "places_reconnecting_banner")
        }
        statusMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.labelSmall,
                color = if (statusIsError) cs.error else cs.primary,
                modifier = Modifier.testTag("places_status_message"),
            )
        }

        PlacesHomeActionsBar(
            currentRegion = currentRegion,
            agentPosition = host.session.agentPosition,
            hideLocation = hideLocation,
            canTeleportHome = canTeleportHome,
            canSetHome = canSetHome,
            onTeleportHome = {
                if (canTeleportHome && runConnectedSessionAction(
                        host.session,
                        disconnectedMsg,
                        { onStatus(true, it) },
                    ) {
                        host.session.teleportHome()
                    }
                ) {
                    onDismiss()
                }
            },
            onSetHome = {
                var ok = false
                if (runConnectedSessionAction(
                        host.session,
                        disconnectedMsg,
                        { onStatus(true, it) },
                    ) {
                        ok = host.session.setHomeHere()
                    }
                ) {
                    val failureMsg = if (host.rlvaEnabled.value && !host.session.rlva.canShowLocation()) {
                        context.getString(UiComponentsR.string.core_notice_rlva_location_restricted)
                    } else {
                        homeSetFailedMsg
                    }
                    onStatus(!ok, if (ok) homeSetSuccessMsg else failureMsg)
                }
            },
        )

        // Quick-teleport SLURL / Region/x/y/z bar with adaptive inline/overflow history navigation
        val historyNavActions = if (teleportHistory.canGoBack || teleportHistory.canGoForward) {
            listOf(
                AdaptiveActionItem(
                    label = stringResource(R.string.shell_root_tp_back),
                    icon = LinkpointIcons.Nav.Back,
                    enabled = canLocationTeleport && teleportHistory.canGoBack,
                    onClick = {
                        if (canLocationTeleport && runConnectedSessionAction(
                                host.session,
                                disconnectedMsg,
                                { onStatus(true, it) },
                            ) {
                                host.session.teleportBack()
                            }
                        ) {
                            onDismiss()
                        }
                    },
                    testTag = "places_tp_back_button",
                ),
                AdaptiveActionItem(
                    label = stringResource(R.string.shell_root_tp_forward),
                    icon = LinkpointIcons.Nav.Forward,
                    enabled = canLocationTeleport && teleportHistory.canGoForward,
                    onClick = {
                        if (canLocationTeleport && runConnectedSessionAction(
                                host.session,
                                disconnectedMsg,
                                { onStatus(true, it) },
                            ) {
                                host.session.teleportForward()
                            }
                        ) {
                            onDismiss()
                        }
                    },
                    testTag = "places_tp_forward_button",
                ),
            )
        } else {
            emptyList()
        }
        val goLabel = stringResource(R.string.dest_teleport_go)
        val triggerQuickTeleport: () -> Unit = {
            val target = PlacesUiLogic.parseQuickTeleportInput(slurlInput)
            if (target != null && canLocationTeleport) {
                onSlurlErrorChange(null)
                onStatus(false, null)
                scope.launch {
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { onStatus(true, it) },
                            onFailure = { failure ->
                                onStatus(
                                    true,
                                    failure.toUserFacingError(
                                        context = context,
                                        fallbackResId = FeatureWorldToolsR.string.world_map_teleport_failed,
                                        logTag = "PlacesQuickTeleport",
                                    ),
                                )
                            },
                        ) {
                            performQuickTeleport(
                                target.region,
                                target.x,
                                target.y,
                                target.z,
                            )
                        }
                    ) {
                        onDismiss()
                    }
                }
            } else if (target == null) {
                onSlurlErrorChange(invalidSlurlMsg)
                onStatus(true, null)
            }
        }
        AdaptiveComposerInputBar(
            horizontalSpacing = density.compactSpacing,
            secondaryActions = historyNavActions,
            leadingSecondaryActions = true,
            overflowButtonTestTag = "places_slurl_more_button",
            overflowMenuTestTag = "places_slurl_more_menu",
            input = {
                ThemedTextField(
                    value = slurlInput,
                    onValueChange = onSlurlInputChange,
                    label = {
                        Text(
                            text = stringResource(R.string.dest_teleport_slurl_label),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    isError = slurlError != null,
                    errorMessage = slurlError,
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(slurlFocusRequester)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("places_slurl_input"),
                )
            },
            primarySubmit = { isCompactBar ->
                if (
                    shouldUseCompactQuickTeleportIconButton(
                        isCompactBar = isCompactBar,
                        fontScale = currentEffectiveFontScale(),
                    )
                ) {
                    ThemedIconButton(
                        enabled = canLocationTeleport && slurlInput.isNotBlank(),
                        onClick = triggerQuickTeleport,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("places_slurl_go_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.World.Compass,
                            contentDescription = goLabel,
                        )
                    }
                } else {
                    ThemedButton(
                        enabled = canLocationTeleport && slurlInput.isNotBlank(),
                        onClick = triggerQuickTeleport,
                        contentPadding = if (isCompactBar) {
                            PaddingValues(
                                horizontal = density.controlHorizontalPadding,
                                vertical = density.controlVerticalPadding,
                            )
                        } else {
                            null
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("places_slurl_go_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.World.Compass,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(
                            text = goLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
        )
    }
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    ThemedIconButton(
        enabled = slurlInput.isNotBlank(),
        onClick = {
            val parsed = SlurlParser.parse(slurlInput)
            if (parsed != null) {
                onSlurlErrorChange(null)
                val slurl = HopTourShareCodec.canonicalSlurl(
                    regionName = parsed.region,
                    x = parsed.x,
                    y = parsed.y,
                    z = parsed.z,
                    gridHost = parsed.gridHost,
                )
                val itinerary = host.hopItineraryController.addStop(
                    itineraryId = null,
                    stop = HopItineraryStop(
                        title = parsed.region,
                        regionName = parsed.region,
                        x = parsed.x,
                        y = parsed.y,
                        z = parsed.z,
                        slurl = slurl,
                        gridScope = parsed.gridHost.orEmpty().ifBlank { activeGridScope },
                    ),
                    defaultItineraryName = defaultTourName,
                )
                onStatus(false, LocaleFormatters.format(addedToTourTemplate, parsed.region, itinerary.name, locale = activeLocale))
            } else {
                onSlurlErrorChange(invalidSlurlMsg)
                onStatus(true, null)
            }
        },
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("places_slurl_add_tour_button"),
    ) {
        val stateTokens = rememberThemedControlStateTokens()
        Icon(
            imageVector = LinkpointIcons.Action.PlaylistAdd,
            contentDescription = stringResource(R.string.hop_itinerary_add_to_tour),
            tint = if (slurlInput.isNotBlank()) cs.primary else stateTokens.iconButtonDisabledContentColor,
        )
    }
}

@Composable
private fun PlacesDrawerDialogsHost(
    host: ViewerHost,
    landmarkTree: app.linkpoint.core.model.LandmarkFolderTree,
    isConnected: Boolean,
    hasTrashFolder: Boolean,
    landmarkDialogs: LandmarkDialogsState,
    showCreateFolderDialog: Boolean,
    newFolderNameInput: String,
    newFolderParentId: UUID?,
    landmarkToMove: Pair<InventoryItem, InventoryItem>?,
    disconnectedMsg: String,
    onNewFolderNameChange: (String) -> Unit,
    onNewFolderParentChange: (UUID?) -> Unit,
    onDismissCreateFolder: () -> Unit,
    onDismissMoveLandmark: () -> Unit,
    onFolderExpanded: (UUID) -> Unit,
    onStatus: (isError: Boolean, msg: String) -> Unit,
) {
    LandmarkDialogsHost(
        host = host,
        state = landmarkDialogs,
        isConnected = isConnected,
        hasTrashFolder = hasTrashFolder,
        disconnectedMsg = disconnectedMsg,
        testTags = LandmarkDialogTestTags.Places,
        onStatus = onStatus,
        landmarkTree = landmarkTree,
        onFolderExpanded = onFolderExpanded,
    )

    if (showCreateFolderDialog) {
        PlacesCreateFolderDialog(
            host = host,
            landmarkTree = landmarkTree,
            isConnected = isConnected,
            newFolderNameInput = newFolderNameInput,
            onNewFolderNameChange = onNewFolderNameChange,
            newFolderParentId = newFolderParentId,
            onNewFolderParentChange = onNewFolderParentChange,
            disconnectedMsg = disconnectedMsg,
            onDismiss = onDismissCreateFolder,
            onFolderExpanded = onFolderExpanded,
            onStatus = onStatus,
        )
    }

    landmarkToMove?.let { (_, targetItem) ->
        PlacesMoveLandmarkDialog(
            host = host,
            targetItem = targetItem,
            landmarkTree = landmarkTree,
            isConnected = isConnected,
            disconnectedMsg = disconnectedMsg,
            onDismiss = onDismissMoveLandmark,
            onFolderExpanded = onFolderExpanded,
            onStatus = onStatus,
        )
    }
}

internal fun clearRecentTeleportHistoryWithUndo(
    host: ViewerHost,
    context: Context,
    snack: SnackbarHostState,
) {
    val (gridKey, snapshot) = host.clearRecentTeleportLocationsWithSnapshot()
    if (snapshot.isEmpty()) return
    val msg = context.resources.getQuantityString(
        R.plurals.shell_teleport_history_cleared_undo,
        snapshot.size,
        snapshot.size,
    )
    val undoLabel = context.getString(UiComponentsR.string.shell_undo_action)
    host.scope.launch(Dispatchers.Main.immediate) {
        val _ = showUndoSnackbar(snack, msg, undoLabel) {
            host.restoreRecentTeleportLocations(gridKey, snapshot)
        }
    }
}

internal fun deleteHopItineraryWithUndo(
    controller: HopItineraryController,
    scope: CoroutineScope,
    context: Context,
    snack: SnackbarHostState,
    itineraryId: String,
) {
    val deleted = controller.deleteItineraryWithUndo(itineraryId) ?: return
    val msg = context.getString(R.string.hop_itinerary_deleted_undo_message, deleted.itinerary.name)
    val undoLabel = context.getString(UiComponentsR.string.shell_undo_action)
    scope.launch(Dispatchers.Main.immediate) {
        val _ = showUndoSnackbar(snack, msg, undoLabel) {
            val _ = controller.restoreItinerary(deleted)
        }
    }
}

internal fun removeHopStopWithUndo(
    controller: HopItineraryController,
    scope: CoroutineScope,
    context: Context,
    snack: SnackbarHostState,
    itineraryId: String,
    stopId: String,
) {
    val deleted = controller.removeStopWithUndo(itineraryId, stopId) ?: return
    val msg = context.getString(R.string.hop_itinerary_stop_removed_undo_message, deleted.stop.title)
    val undoLabel = context.getString(UiComponentsR.string.shell_undo_action)
    scope.launch(Dispatchers.Main.immediate) {
        val _ = showUndoSnackbar(snack, msg, undoLabel) {
            val _ = controller.restoreStop(deleted)
        }
    }
}

@Composable
private fun PlacesDrawerEmbeddedPanel(
    isFullWidth: Boolean,
    isWideTileViewActive: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (panelModifier: Modifier) -> Unit,
) {
    val hostSnack = LocalSnackbarHostState.current
    val localSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: localSnack
    val widthPolicy = when {
        isFullWidth -> PanelContentWidthPolicy.FULL_WORKSPACE
        isWideTileViewActive -> PanelContentWidthPolicy.WIDE_GRID
        else -> PanelContentWidthPolicy.READING
    }
    Box(modifier = modifier.fillMaxWidth()) {
        ResponsiveScreenContainer(
            modifier = Modifier.fillMaxWidth(),
            widthPolicy = widthPolicy,
            fillMaxHeight = false,
            contentPadding = PaddingValues(),
        ) {
            CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                content(
                    Modifier
                        .fillMaxWidth()
                        .testTag("places_drawer"),
                )
            }
        }
        if (hostSnack == null) {
            LinkpointSnackbarHost(
                hostState = localSnack,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun PlacesTabStrip(
    effectiveTab: PlacesTab,
    onSelectTab: (PlacesTab) -> Unit,
) {
    val favoritesLabel = stringResource(R.string.world_places_tab_favorites)
    val landmarksLabel = stringResource(R.string.world_places_tab_landmarks)
    val historyLabel = stringResource(R.string.world_places_tab_history)
    val destinationsLabel = stringResource(R.string.world_places_tab_destinations)
    val itinerariesLabel = stringResource(R.string.world_places_tab_itineraries)
    val trackerLabel = stringResource(R.string.world_places_tab_tracker)
    val tabEntries = remember(
        favoritesLabel,
        landmarksLabel,
        historyLabel,
        destinationsLabel,
        itinerariesLabel,
        trackerLabel,
    ) {
        listOf(
            SubViewEntry(id = "favorites", label = favoritesLabel),
            SubViewEntry(id = "landmarks", label = landmarksLabel),
            SubViewEntry(id = "history", label = historyLabel),
            SubViewEntry(id = "destinations", label = destinationsLabel),
            SubViewEntry(id = "itineraries", label = itinerariesLabel),
            SubViewEntry(id = "tracker", label = trackerLabel),
        )
    }
    ThemedSegmentedSubViewBar(
        entries = tabEntries,
        selectedId = effectiveTab.name.lowercase(),
        onSelect = { id ->
            PlacesTab.entries.firstOrNull { it.name.lowercase() == id }?.let(onSelectTab)
        },
        compact = true,
        hideOnLcars = false,
        rowTestTag = "places_tab_strip",
        testTagProvider = { entry -> "places_tab_${entry.id}" },
    )
}
