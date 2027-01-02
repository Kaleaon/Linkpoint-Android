package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopTourShareCodec
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.HopItineraryController
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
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
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID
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
    val cs = MaterialTheme.colorScheme
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val favorites by host.session.favoriteLandmarks.collectAsStateWithLifecycle()
    val allLandmarks by host.session.allLandmarks.collectAsStateWithLifecycle()
    val placesSnapshot by host.session.placesInventorySnapshot.collectAsStateWithLifecycle()
    val recentLocations by host.recentTeleportLocations.collectAsStateWithLifecycle()
    val teleportHistory by host.session.teleportHistory.collectAsStateWithLifecycle()
    val showFavoritesBar by host.showFavoritesBar.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val hideLocation = remember(rlvaEnabled, rlvaRestrictions, privacyShield) {
        privacyShield.effectiveHideLocation(
            rlvaHidesLocation = rlvaEnabled && !host.session.rlva.canShowLocation(),
        )
    }
    val landmarkTeleportAllowed = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canTeleportLandmark()
    }
    val locationTeleportAllowed = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canTeleportLocation()
    }
    val canLocationTeleport = PlacesUiLogic.canExecuteLocationTeleport(
        connectionState = sessionState,
        rlvaEnabled = rlvaEnabled,
        canTeleportLocation = locationTeleportAllowed,
    )
    val activeGrid by host.activeGrid.collectAsStateWithLifecycle()
    val hopItineraryState by host.hopItineraryController.state.collectAsStateWithLifecycle()
    val regionTrackerState by host.regionTrackerController.state.collectAsStateWithLifecycle()
    DisposableEffect(host.hopItineraryController, host.regionTrackerController) {
        host.hopItineraryController.onPanelOpened()
        host.regionTrackerController.onPanelOpened()
        onDispose {
            host.hopItineraryController.onPanelClosed()
            host.regionTrackerController.onPanelClosed()
        }
    }
    val destinationsUrl = remember(activeGrid) {
        PlacesUiLogic.destinationsUrlForGrid(activeGrid)
    }

    val requestedTab by host.placesDrawerTab.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(requestedTab) }
    var destinationsExpanded by rememberSaveable { mutableStateOf(false) }
    var slurlInput by rememberSaveable { mutableStateOf("") }
    var slurlError by remember { mutableStateOf<String?>(null) }
    var destinationsReloadNonce by remember { mutableIntStateOf(0) }
    var landmarkFilter by rememberSaveable { mutableStateOf("") }
    var historySearchQuery by rememberSaveable { mutableStateOf("") }
    var favoritesReorderMode by rememberSaveable { mutableStateOf(false) }
    var expandedLandmarkFolderIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var otherFoldersExpanded by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(true) }
    val slurlFocusRequester = remember { FocusRequester() }
    val landmarkDialogs = rememberLandmarkDialogsState()
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderNameInput by remember { mutableStateOf("") }
    var newFolderParentId by remember { mutableStateOf<UUID?>(null) }
    var landmarkToMove by remember { mutableStateOf<Pair<InventoryItem, InventoryItem>?>(null) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    LocalRecompositionObserver.current?.invoke("PlacesDrawer")
    val currentRegion by host.session.region.collectAsStateWithLifecycle()
    val currentParcel by host.session.parcel.collectAsStateWithLifecycle()
    val resolvedLandmarks by host.session.resolvedLandmarks.collectAsStateWithLifecycle()
    val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
    val mapBlocksFetchedAtMs by host.session.mapBlocksFetchedAtMs.collectAsStateWithLifecycle()
    val canSaveHere = PlacesUiLogic.canSaveLandmarkHere(isConnected, currentRegion?.name, hideLocation = hideLocation)
    val canSetHome = PlacesUiLogic.canSaveLandmarkHere(isConnected, currentRegion?.name, hideLocation = hideLocation)
    val canTeleportHome = isConnected && canLocationTeleport && landmarkTeleportAllowed
    LaunchedEffect(hideLocation) {
        if (hideLocation) {
            landmarkDialogs.dismissCreate()
            landmarkDialogs.qrLocationToShare = null
        }
    }
    val hasTrashFolder = placesSnapshot.hasTrashFolder
    val landmarkTree = placesSnapshot.landmarkTree

    val homeSetSuccessMsg = stringResource(R.string.world_map_home_set_success)
    val homeSetFailedMsg = stringResource(R.string.world_map_home_set_failed)
    val slurlCopiedMsg = stringResource(R.string.world_places_slurl_copied)
    val invalidSlurlMsg = stringResource(R.string.world_places_invalid_slurl)
    val pendingMsg = stringResource(R.string.world_places_landmark_pending)
    val unresolvedMsg = stringResource(R.string.world_places_landmark_unresolved)
    val readOnlyMsg = stringResource(R.string.world_places_landmark_readonly)
    val otherFoldersLabel = stringResource(R.string.world_places_folder_other)
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val defaultTourName = stringResource(R.string.hop_itinerary_default_name)
    val addedToTourTemplate = stringResource(R.string.hop_itinerary_added_stop_status)
    val activeGridScope = remember(activeGrid) { host.prefs.resolveGridScope(host.activeGridCacheKey.value) }

    val actions = PlacesDrawerActions(
        host = host,
        scope = scope,
        clipboard = clipboard,
        landmarkDialogs = landmarkDialogs,
        hideLocation = hideLocation,
        currentRegion = currentRegion,
        currentParcel = currentParcel,
        landmarkTree = landmarkTree,
        resolvedLandmarks = resolvedLandmarks,
        mapBlocks = mapBlocks,
        activeGridScope = activeGridScope,
        activeLocale = activeLocale,
        defaultTourName = defaultTourName,
        addedToTourTemplate = addedToTourTemplate,
        slurlCopiedMsg = slurlCopiedMsg,
        pendingMsg = pendingMsg,
        unresolvedMsg = unresolvedMsg,
        readOnlyMsg = readOnlyMsg,
        onStatus = { isError, msg ->
            statusIsError = isError
            statusMessage = msg
        },
        onRequestMoveLandmark = { landmarkToMove = it },
    )

    val effectiveTab = PlacesUiLogic.resolveSelectedTab(selectedTab, destinationsUrl)
    val isFullWidth = effectiveTab == PlacesTab.DESTINATIONS && destinationsExpanded
    val currentOnDestinationsExpandedChanged by rememberUpdatedState(onDestinationsExpandedChanged)
    LaunchedEffect(isFullWidth) {
        currentOnDestinationsExpandedChanged?.invoke(isFullWidth)
    }
    DisposableEffect(Unit) {
        onDispose {
            currentOnDestinationsExpandedChanged?.invoke(false)
        }
    }
    var localCollapsed by rememberSaveable { mutableStateOf(false) }
    val collapsed = collapsedOverride ?: localCollapsed
    val toggleCollapsed: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            localCollapsed = !localCollapsed
        }
    }
    LaunchedEffect(requestedTab) {
        selectedTab = requestedTab
    }

    LaunchedEffect(isConnected) {
        if (isConnected) {
            statusMessage = null
            val _ = runConnectedSessionAction(host.session) {
                host.session.loadPlacesFolders()
                host.session.resolveLandmarksForMap()
            }
        }
    }

    LaunchedEffect(isConnected, favorites.size, allLandmarks.size) {
        if (isConnected && (favorites.isNotEmpty() || allLandmarks.isNotEmpty())) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.resolveLandmarksForMap()
            }
        }
    }

    val filteredLandmarks = remember(allLandmarks, landmarkFilter) {
        PlacesUiLogic.filterLandmarks(allLandmarks, landmarkFilter)
    }
    val flattenedLandmarkRows = remember(landmarkTree, expandedLandmarkFolderIds, otherFoldersExpanded) {
        PlacesUiLogic.flattenLandmarkTreeForDisplay(
            tree = landmarkTree,
            expandedFolderIds = expandedLandmarkFolderIds,
            otherExpanded = otherFoldersExpanded,
        )
    }
    val filteredHistory = remember(recentLocations, historySearchQuery) {
        PlacesUiLogic.filterHistory(recentLocations, historySearchQuery)
    }
    val historySections = remember(filteredHistory) {
        PlacesUiLogic.groupHistoryByDate(filteredHistory)
    }

    val isCompactHeight = LocalWindowLayoutClass.current.isCompactHeight
    val (placesTileView, onTogglePlacesTileView, drawerMaxWidth, isWideTileViewActive) = rememberPlacesTileViewState(
        host,
        effectiveTab,
        favoritesReorderMode,
    )
    val placesWidthPolicy = when {
        isFullWidth -> PanelContentWidthPolicy.FULL_WORKSPACE
        isWideTileViewActive -> PanelContentWidthPolicy.WIDE_GRID
        else -> PanelContentWidthPolicy.READING
    }

    val placesTitle = stringResource(R.string.world_map_places)
    val placesPanelFocusController = rememberMovableFocusController(embeddedInSheet)
    val currentPlacesPanelContent = rememberUpdatedState<
        @Composable (
            onCloseAction: () -> Unit,
            panelModifier: Modifier,
            showCollapseToggle: Boolean,
            panelFillHeight: Boolean,
        ) -> Unit,
        > { onCloseAction, panelModifier, showCollapseToggle, panelFillHeight ->
        val density = LocalLinkpointDensity.current
        ThemedToolPanel(
            title = placesTitle,
            subtitle = "${favorites.size} ${stringResource(R.string.world_places_tab_favorites)} · ${allLandmarks.size} ${stringResource(R.string.world_places_tab_landmarks)}",
            accentColor = cs.primary,
            onClose = onCloseAction,
            closeTestTag = "places_drawer_close",
            compactBodyHeaderReserve = 220.dp,
            closeContentDescription = stringResource(R.string.world_places_close_cd),
            playCloseSound = false,
            showBody = if (showCollapseToggle) !collapsed else true,
            headerActions = {
                PlacesPanelHeaderActions(
                    currentRegion = currentRegion,
                    canSaveHere = canSaveHere,
                    isConnected = isConnected,
                    showCollapseToggle = showCollapseToggle,
                    collapsed = collapsed,
                    hideLocation = hideLocation,
                    onCreateLandmarkHere = {
                        actions.openCreateLandmarkDialog(pinDefault = selectedTab == PlacesTab.FAVORITES)
                    },
                    onShareCurrentQr = { regionName ->
                        if (hideLocation) return@PlacesPanelHeaderActions
                        val currentPos = host.session.agentPosition.value
                        val sx = currentPos?.x?.toInt() ?: 128
                        val sy = currentPos?.y?.toInt() ?: 128
                        val sz = currentPos?.z?.toInt() ?: 30
                        val slurl = PairingPayloadCodec.encodeSlurl(regionName, sx, sy, sz)
                        if (slurl != null) {
                            landmarkDialogs.qrLocationToShare = "$regionName ($sx, $sy, $sz)" to slurl
                        }
                    },
                    onToggleCollapsed = toggleCollapsed,
                )
            },
            scrollableBody = false,
            compactHeightScrollAdaptive = true,
            compactMinBodyHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP +
                if (rememberIsCompactViewport()) 460.dp else 160.dp,
            embeddedInSheet = true,
            fillHeight = panelFillHeight,
            widthPolicy = placesWidthPolicy,
            bodyPaddingOverride = if (isCompactHeight) {
                PaddingValues(
                    horizontal = density.controlHorizontalPadding,
                    vertical = density.compactSpacing,
                )
            } else {
                null
            },
            bodySpacingOverride = if (isCompactHeight) density.microSpacing else null,
            stargateChevronIndex = effectiveTab.ordinal,
            stargateChevronTestTag = "places_drawer_stargate_chevron_accent",
            modifier = panelModifier.movableFocusPreserving(placesPanelFocusController),
        ) {
            val placesQuickHeaderContent: @Composable () -> Unit = {
                PlacesQuickHeaderContent(
                    host = host,
                    isCompactHeight = isCompactHeight,
                    isConnected = isConnected,
                    statusMessage = statusMessage,
                    statusIsError = statusIsError,
                    currentRegion = currentRegion,
                    hideLocation = hideLocation,
                    canTeleportHome = canTeleportHome,
                    canSetHome = canSetHome,
                    canLocationTeleport = canLocationTeleport,
                    teleportHistory = teleportHistory,
                    slurlInput = slurlInput,
                    slurlError = slurlError,
                    slurlFocusRequester = slurlFocusRequester,
                    disconnectedMsg = disconnectedMsg,
                    homeSetSuccessMsg = homeSetSuccessMsg,
                    homeSetFailedMsg = homeSetFailedMsg,
                    invalidSlurlMsg = invalidSlurlMsg,
                    activeGridScope = activeGridScope,
                    defaultTourName = defaultTourName,
                    addedToTourTemplate = addedToTourTemplate,
                    onSlurlInputChange = {
                        slurlInput = it
                        slurlError = null
                        statusMessage = null
                    },
                    onSlurlErrorChange = { slurlError = it },
                    onStatus = { isError, msg ->
                        statusIsError = isError
                        statusMessage = msg
                    },
                    onDismiss = onDismiss,
                    performQuickTeleport = performQuickTeleport,
                )
            }

            // Horizontally scrollable tab selector (48.dp minimum touch target, unclipped labels)
            PlacesTabStrip(
                effectiveTab = effectiveTab,
                onSelectTab = { tab ->
                    selectedTab = tab
                    host.placesDrawerTab.value = tab
                },
            )

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            PlacesDrawerTabBody(
                host = host,
                effectiveTab = effectiveTab,
                placesSnapshot = placesSnapshot,
                favorites = favorites,
                resolvedLandmarks = resolvedLandmarks,
                mapBlocks = mapBlocks,
                mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
                showFavoritesBar = showFavoritesBar,
                favoritesReorderMode = favoritesReorderMode,
                onFavoritesReorderModeChange = { favoritesReorderMode = it },
                placesTileView = placesTileView,
                onTogglePlacesTileView = onTogglePlacesTileView,
                isConnected = isConnected,
                landmarkTeleportAllowed = landmarkTeleportAllowed,
                canLocationTeleport = canLocationTeleport,
                canSaveHere = canSaveHere,
                hideLocation = hideLocation,
                landmarkDialogs = landmarkDialogs,
                landmarkTree = landmarkTree,
                landmarkFilter = landmarkFilter,
                onLandmarkFilterChange = { landmarkFilter = it },
                filteredLandmarks = filteredLandmarks,
                flattenedLandmarkRows = flattenedLandmarkRows,
                expandedLandmarkFolderIds = expandedLandmarkFolderIds,
                onExpandedLandmarkFolderIdsChange = { expandedLandmarkFolderIds = it },
                otherFoldersExpanded = otherFoldersExpanded,
                onOtherFoldersExpandedChange = { otherFoldersExpanded = it },
                otherFoldersLabel = otherFoldersLabel,
                recentLocations = recentLocations,
                historySearchQuery = historySearchQuery,
                onHistorySearchQueryChange = { historySearchQuery = it },
                historySections = historySections,
                activeGrid = activeGrid,
                destinationsUrl = destinationsUrl,
                destinationsExpanded = destinationsExpanded,
                onToggleDestinationsExpanded = { destinationsExpanded = !destinationsExpanded },
                destinationsReloadNonce = destinationsReloadNonce,
                onReloadDestinations = { destinationsReloadNonce++ },
                slurlFocusRequester = slurlFocusRequester,
                isCompactHeight = isCompactHeight,
                hopItineraryState = hopItineraryState,
                regionTrackerState = regionTrackerState,
                disconnectedMsg = disconnectedMsg,
                actions = actions,
                onStatus = { isError, msg ->
                    statusIsError = isError
                    statusMessage = msg
                },
                onRequestNewFolder = {
                    newFolderNameInput = ""
                    newFolderParentId = landmarkTree.rootFolderId
                    showCreateFolderDialog = true
                },
                onRequestReorderFavorites = {
                    favoritesReorderMode = true
                    selectedTab = PlacesTab.FAVORITES
                    host.placesDrawerTab.value = PlacesTab.FAVORITES
                },
                onDismiss = onDismiss,
                headerContent = placesQuickHeaderContent,
            )
        }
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
            isFullWidth = isFullWidth,
            isWideTileViewActive = isWideTileViewActive,
            modifier = modifier,
        ) { embeddedModifier ->
            placesPanelContent(
                onDismiss,
                embeddedModifier,
                true,
                !collapsed,
            )
        }
    } else {
        PlacesDrawerModalOverlay(
            placesTitle = placesTitle,
            isFullWidth = isFullWidth,
            maxWidth = drawerMaxWidth,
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
        landmarkTree = landmarkTree,
        isConnected = isConnected,
        hasTrashFolder = hasTrashFolder,
        landmarkDialogs = landmarkDialogs,
        showCreateFolderDialog = showCreateFolderDialog,
        newFolderNameInput = newFolderNameInput,
        newFolderParentId = newFolderParentId,
        landmarkToMove = landmarkToMove,
        disconnectedMsg = disconnectedMsg,
        onNewFolderNameChange = { newFolderNameInput = it },
        onNewFolderParentChange = { newFolderParentId = it },
        onDismissCreateFolder = { showCreateFolderDialog = false },
        onDismissMoveLandmark = { landmarkToMove = null },
        onFolderExpanded = { folderId ->
            expandedLandmarkFolderIds = expandedLandmarkFolderIds + folderId
        },
        onStatus = { isError, msg ->
            statusIsError = isError
            statusMessage = msg
        },
    )
}

private class PlacesDrawerActions(
    private val host: ViewerHost,
    private val scope: CoroutineScope,
    private val clipboard: androidx.compose.ui.platform.Clipboard,
    private val landmarkDialogs: LandmarkDialogsState,
    private val hideLocation: Boolean,
    private val currentRegion: app.linkpoint.core.model.RegionInfo?,
    private val currentParcel: app.linkpoint.core.model.ParcelInfo?,
    private val landmarkTree: app.linkpoint.core.model.LandmarkFolderTree,
    private val resolvedLandmarks: Map<UUID, app.linkpoint.core.tools.ResolvedLandmark>,
    private val mapBlocks: Map<Pair<Int, Int>, app.linkpoint.core.net.MapBlockInfo>,
    private val activeGridScope: String,
    private val activeLocale: java.util.Locale,
    private val defaultTourName: String,
    private val addedToTourTemplate: String,
    private val slurlCopiedMsg: String,
    private val pendingMsg: String,
    private val unresolvedMsg: String,
    private val readOnlyMsg: String,
    private val onStatus: (Boolean, String?) -> Unit,
    private val onRequestMoveLandmark: (Pair<InventoryItem, InventoryItem>) -> Unit,
) {
    fun addHistoryToTour(entry: TeleportHistoryEntry) {
        if (hideLocation) return
        val sx = entry.x.toInt()
        val sy = entry.y.toInt()
        val sz = entry.z.toInt()
        val slurl = PairingPayloadCodec.encodeSlurl(entry.regionName, sx, sy, sz)
            ?: HopTourShareCodec.canonicalSlurl(entry.regionName, sx, sy, sz)
        val itinerary = host.hopItineraryController.addStop(
            itineraryId = null,
            stop = HopItineraryStop(
                title = entry.regionName,
                regionName = entry.regionName,
                x = sx,
                y = sy,
                z = sz,
                slurl = slurl,
                gridScope = activeGridScope,
            ),
            defaultItineraryName = defaultTourName,
        )
        onStatus(false, LocaleFormatters.format(addedToTourTemplate, entry.regionName, itinerary.name, locale = activeLocale))
    }

    fun openCreateLandmarkDialog(
        pinDefault: Boolean,
        prefillName: String? = null,
        prefillDescription: String? = null,
    ) {
        if (hideLocation) return
        val name: String
        val description: String
        if (prefillName != null) {
            name = prefillName
            description = prefillDescription.orEmpty()
        } else {
            val regionName = currentRegion?.name?.takeIf { it.isNotBlank() } ?: return
            val currentPos = host.session.agentPosition.value
            val sx = currentPos?.x?.toInt() ?: 128
            val sy = currentPos?.y?.toInt() ?: 128
            val sz = currentPos?.z?.toInt() ?: 30
            name = PlacesUiLogic.defaultLandmarkName(
                regionName = regionName,
                parcelName = currentParcel?.name,
                x = sx,
                y = sy,
                z = sz,
            )
            description = ""
        }
        landmarkDialogs.openCreate(
            name = name,
            description = description,
            pinToFavorites = pinDefault,
            targetFolderId = landmarkTree.rootFolderId ?: landmarkTree.destinationFolders.firstOrNull()?.folderId,
        )
    }

    fun requestMoveLandmark(item: InventoryItem) {
        val inv = host.session.inventory.value
        if (!PlacesUiLogic.canMutateLandmark(item, inv)) {
            onStatus(true, readOnlyMsg)
            return
        }
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        onRequestMoveLandmark(item to target)
    }

    fun copyHistorySlurl(entry: TeleportHistoryEntry) {
        if (hideLocation) return
        val sx = entry.x.toInt()
        val sy = entry.y.toInt()
        val sz = entry.z.toInt()
        val slurl = PairingPayloadCodec.encodeSlurl(
            regionName = entry.regionName,
            x = sx,
            y = sy,
            z = sz,
        )
        if (slurl == null) {
            onStatus(true, unresolvedMsg)
            return
        }
        val _ = scope.launch {
            clipboard.setClipEntry(ClipData.newPlainText(entry.regionName, slurl).toClipEntry())
        }
        onStatus(false, slurlCopiedMsg)
    }

    private suspend fun resolveLandmarkLocation(item: InventoryItem): ResolvedLandmarkDestination? = PlacesUiLogic.resolveLandmarkDestination(
        item = item,
        inv = host.session.inventory.value,
        resolvedLandmarks = resolvedLandmarks,
        mapBlocks = mapBlocks,
        currentRegion = currentRegion,
        fetchLandmarkAsset = host.session::fetchLandmarkAsset,
    )

    fun addLandmarkToTour(item: InventoryItem) {
        val inv = host.session.inventory.value
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        val assetId = target.assetId ?: item.assetId
        val cached = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id]
        val immediate = PlacesUiLogic.resolveCachedLandmarkDestination(
            item = item,
            inv = inv,
            resolvedLandmarks = resolvedLandmarks,
        )
        if (immediate != null) {
            val dest = immediate.destination
            val itinerary = host.hopItineraryController.addStop(
                itineraryId = null,
                stop = HopItineraryStop(
                    title = item.name.ifBlank { dest.region },
                    regionName = dest.region,
                    x = dest.x,
                    y = dest.y,
                    z = dest.z,
                    slurl = immediate.slurl,
                    gridScope = activeGridScope,
                    landmarkAssetId = assetId?.toString(),
                ),
                defaultItineraryName = defaultTourName,
            )
            onStatus(false, LocaleFormatters.format(addedToTourTemplate, item.name.ifBlank { dest.region }, itinerary.name, locale = activeLocale))
            return
        }
        val _ = scope.launch {
            val resolved = resolveLandmarkLocation(item)
            if (resolved != null) {
                val dest = resolved.destination
                val itinerary = host.hopItineraryController.addStop(
                    itineraryId = null,
                    stop = HopItineraryStop(
                        title = item.name.ifBlank { dest.region },
                        regionName = dest.region,
                        x = dest.x,
                        y = dest.y,
                        z = dest.z,
                        slurl = resolved.slurl,
                        gridScope = activeGridScope,
                        landmarkAssetId = assetId?.toString(),
                    ),
                    defaultItineraryName = defaultTourName,
                )
                onStatus(false, LocaleFormatters.format(addedToTourTemplate, item.name.ifBlank { dest.region }, itinerary.name, locale = activeLocale))
            } else {
                onStatus(true, if (PlacesUiLogic.isPendingResolution(cached)) pendingMsg else unresolvedMsg)
            }
        }
    }

    fun copyLandmarkSlurl(item: InventoryItem) {
        val inv = host.session.inventory.value
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        val cached = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id]
        val immediate = PlacesUiLogic.formatLandmarkSlurl(cached, fallbackItem = null)
        if (immediate != null) {
            val _ = scope.launch {
                clipboard.setClipEntry(
                    ClipData.newPlainText("SLurl", immediate.second).toClipEntry(),
                )
            }
            onStatus(false, slurlCopiedMsg)
            return
        }
        val _ = scope.launch {
            val resolved = resolveLandmarkLocation(item)
            if (resolved != null) {
                clipboard.setClipEntry(
                    ClipData.newPlainText("SLurl", resolved.slurl).toClipEntry(),
                )
                onStatus(false, slurlCopiedMsg)
            } else {
                onStatus(true, if (PlacesUiLogic.isPendingResolution(cached)) pendingMsg else unresolvedMsg)
            }
        }
    }

    fun shareLandmarkSlurl(item: InventoryItem) {
        val inv = host.session.inventory.value
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        val cached = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id]
        val immediate = PlacesUiLogic.formatLandmarkSlurl(cached, fallbackItem = null)
        if (immediate != null) {
            onStatus(false, null)
            landmarkDialogs.qrLocationToShare = immediate
            return
        }
        val _ = scope.launch {
            val resolved = resolveLandmarkLocation(item)
            if (resolved != null) {
                onStatus(false, null)
                landmarkDialogs.qrLocationToShare = resolved.destination.toDisplayLabel() to resolved.slurl
            } else {
                onStatus(true, if (PlacesUiLogic.isPendingResolution(cached)) pendingMsg else unresolvedMsg)
            }
        }
    }

    fun previewLandmarkOnMap(item: InventoryItem) {
        val inv = host.session.inventory.value
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        val cached = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id]
        val cachedRegion = cached?.regionName?.takeIf { it.isNotBlank() }
        if (cachedRegion != null) {
            onStatus(false, null)
            host.previewRegionOnMap(cachedRegion)
            return
        }
        val _ = scope.launch {
            val resolved = resolveLandmarkLocation(item)
            if (resolved != null) {
                onStatus(false, null)
                host.previewRegionOnMap(resolved.destination.region)
            } else {
                onStatus(true, if (PlacesUiLogic.isPendingResolution(cached)) pendingMsg else unresolvedMsg)
            }
        }
    }

    fun requestEditLandmark(item: InventoryItem) {
        val inv = host.session.inventory.value
        if (!PlacesUiLogic.canMutateLandmark(item, inv)) {
            onStatus(true, readOnlyMsg)
            return
        }
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        landmarkDialogs.landmarkToEdit = item to target
    }

    fun requestDeleteLandmark(item: InventoryItem) {
        val inv = host.session.inventory.value
        if (!PlacesUiLogic.canMutateLandmark(item, inv)) {
            onStatus(true, readOnlyMsg)
            return
        }
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        landmarkDialogs.landmarkToDelete = item to target
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.PlacesDrawerTabBody(
    host: ViewerHost,
    effectiveTab: PlacesTab,
    placesSnapshot: app.linkpoint.core.model.PlacesInventorySnapshot,
    favorites: List<InventoryItem>,
    resolvedLandmarks: Map<UUID, app.linkpoint.core.tools.ResolvedLandmark>,
    mapBlocks: Map<Pair<Int, Int>, app.linkpoint.core.net.MapBlockInfo>,
    mapBlocksFetchedAtMs: Long,
    showFavoritesBar: Boolean,
    favoritesReorderMode: Boolean,
    onFavoritesReorderModeChange: (Boolean) -> Unit,
    placesTileView: Boolean,
    onTogglePlacesTileView: () -> Unit,
    isConnected: Boolean,
    landmarkTeleportAllowed: Boolean,
    canLocationTeleport: Boolean,
    canSaveHere: Boolean,
    hideLocation: Boolean,
    landmarkDialogs: LandmarkDialogsState,
    landmarkTree: app.linkpoint.core.model.LandmarkFolderTree,
    landmarkFilter: String,
    onLandmarkFilterChange: (String) -> Unit,
    filteredLandmarks: List<InventoryItem>,
    flattenedLandmarkRows: List<LandmarkTreeDisplayRow>,
    expandedLandmarkFolderIds: Set<UUID>,
    onExpandedLandmarkFolderIdsChange: (Set<UUID>) -> Unit,
    otherFoldersExpanded: Boolean,
    onOtherFoldersExpandedChange: (Boolean) -> Unit,
    otherFoldersLabel: String,
    recentLocations: List<TeleportHistoryEntry>,
    historySearchQuery: String,
    onHistorySearchQueryChange: (String) -> Unit,
    historySections: List<HistoryDateSection>,
    activeGrid: app.linkpoint.core.login.Grid,
    destinationsUrl: String,
    destinationsExpanded: Boolean,
    onToggleDestinationsExpanded: () -> Unit,
    destinationsReloadNonce: Int,
    onReloadDestinations: () -> Unit,
    slurlFocusRequester: FocusRequester,
    isCompactHeight: Boolean,
    hopItineraryState: app.linkpoint.viewer.HopItineraryUiState,
    regionTrackerState: app.linkpoint.viewer.RegionTrackerUiState,
    disconnectedMsg: String,
    actions: PlacesDrawerActions,
    onStatus: (Boolean, String?) -> Unit,
    onRequestNewFolder: () -> Unit,
    onRequestReorderFavorites: () -> Unit,
    onDismiss: () -> Unit,
    headerContent: @Composable () -> Unit,
) {
    when (effectiveTab) {
        PlacesTab.FAVORITES -> {
            PlacesFavoritesTabContent(
                host = host,
                placesSnapshot = placesSnapshot,
                favorites = favorites,
                resolvedLandmarks = resolvedLandmarks,
                mapBlocks = mapBlocks,
                mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
                showFavoritesBar = showFavoritesBar,
                favoritesReorderMode = favoritesReorderMode,
                onFavoritesReorderModeChange = onFavoritesReorderModeChange,
                tileView = placesTileView,
                onToggleTileView = onTogglePlacesTileView,
                isConnected = isConnected,
                landmarkTeleportAllowed = landmarkTeleportAllowed,
                isMutatingLandmark = landmarkDialogs.isMutatingLandmark,
                hasDestinationFolders = landmarkTree.destinationFolders.isNotEmpty(),
                disconnectedMsg = disconnectedMsg,
                onStatusError = { msg -> onStatus(true, msg) },
                onDismiss = onDismiss,
                onCopySlurl = actions::copyLandmarkSlurl,
                onShareSlurl = actions::shareLandmarkSlurl,
                onPreviewOnMap = actions::previewLandmarkOnMap,
                onEdit = actions::requestEditLandmark,
                onMove = actions::requestMoveLandmark,
                onDelete = actions::requestDeleteLandmark,
                headerContent = headerContent,
                onAddToTour = actions::addLandmarkToTour,
            )
        }

        PlacesTab.LANDMARKS -> {
            PlacesLandmarksTabContent(
                host = host,
                placesSnapshot = placesSnapshot,
                favorites = favorites,
                resolvedLandmarks = resolvedLandmarks,
                mapBlocks = mapBlocks,
                mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
                landmarkTree = landmarkTree,
                landmarkFilter = landmarkFilter,
                onLandmarkFilterChange = onLandmarkFilterChange,
                filteredLandmarks = filteredLandmarks,
                flattenedLandmarkRows = flattenedLandmarkRows,
                expandedLandmarkFolderIds = expandedLandmarkFolderIds,
                onExpandedLandmarkFolderIdsChange = onExpandedLandmarkFolderIdsChange,
                otherFoldersExpanded = otherFoldersExpanded,
                onOtherFoldersExpandedChange = onOtherFoldersExpandedChange,
                otherFoldersLabel = otherFoldersLabel,
                tileView = placesTileView,
                onToggleTileView = onTogglePlacesTileView,
                isConnected = isConnected,
                landmarkTeleportAllowed = landmarkTeleportAllowed,
                isMutatingLandmark = landmarkDialogs.isMutatingLandmark,
                disconnectedMsg = disconnectedMsg,
                onStatusError = { msg -> onStatus(true, msg) },
                onRequestNewFolder = onRequestNewFolder,
                onRequestReorderFavorites = onRequestReorderFavorites,
                onDismiss = onDismiss,
                onCopySlurl = actions::copyLandmarkSlurl,
                onShareSlurl = actions::shareLandmarkSlurl,
                onPreviewOnMap = actions::previewLandmarkOnMap,
                onEdit = actions::requestEditLandmark,
                onMove = actions::requestMoveLandmark,
                onDelete = actions::requestDeleteLandmark,
                headerContent = headerContent,
                onAddToTour = actions::addLandmarkToTour,
            )
        }

        PlacesTab.HISTORY -> {
            PlacesHistoryTabContent(
                host = host,
                recentLocations = recentLocations,
                mapBlocks = mapBlocks,
                mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
                historySearchQuery = historySearchQuery,
                onHistorySearchQueryChange = onHistorySearchQueryChange,
                historySections = historySections,
                canLocationTeleport = canLocationTeleport,
                canSaveHere = canSaveHere,
                hideLocation = hideLocation,
                onDismiss = onDismiss,
                onCopyHistorySlurl = actions::copyHistorySlurl,
                onSaveHistoryAsLandmark = { entry ->
                    if (hideLocation) return@PlacesHistoryTabContent
                    val sx = entry.x.toInt()
                    val sy = entry.y.toInt()
                    val sz = entry.z.toInt()
                    val label = "${entry.regionName} ($sx, $sy, $sz)"
                    actions.openCreateLandmarkDialog(
                        pinDefault = false,
                        prefillName = label,
                        prefillDescription = label,
                    )
                },
                onShareHistoryQr = { label, slurl ->
                    if (hideLocation) return@PlacesHistoryTabContent
                    landmarkDialogs.qrLocationToShare = label to slurl
                },
                headerContent = headerContent,
                onAddHistoryToTour = actions::addHistoryToTour,
            )
        }

        PlacesTab.DESTINATIONS -> {
            PlacesDestinationsTabContent(
                host = host,
                activeGrid = activeGrid,
                destinationsUrl = destinationsUrl,
                destinationsExpanded = destinationsExpanded,
                onToggleDestinationsExpanded = onToggleDestinationsExpanded,
                destinationsReloadNonce = destinationsReloadNonce,
                onReloadDestinations = onReloadDestinations,
                slurlFocusRequester = slurlFocusRequester,
                onDismiss = onDismiss,
                isCompactHeight = isCompactHeight,
                headerContent = headerContent,
            )
        }

        PlacesTab.ITINERARIES -> {
            val ctx = LocalContext.current
            val snack = LocalSnackbarHostState.current
            HopItineraryPanel(
                state = hopItineraryState,
                canTeleport = canLocationTeleport,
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
                onStatusMessage = { msg, isErr -> onStatus(isErr, msg) },
            )
        }

        PlacesTab.TRACKER -> {
            PlacesRegionTrackerTabContent(
                state = regionTrackerState,
                isConnected = isConnected,
                canTeleport = canLocationTeleport,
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
                onStatusMessage = { msg, isErr -> onStatus(isErr, msg) },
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
                                        fallbackResId = R.string.world_map_teleport_failed,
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
    val undoLabel = context.getString(R.string.shell_undo_action)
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
    val undoLabel = context.getString(R.string.shell_undo_action)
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
    val undoLabel = context.getString(R.string.shell_undo_action)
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
