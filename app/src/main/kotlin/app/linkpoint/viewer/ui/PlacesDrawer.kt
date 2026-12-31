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
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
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
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.AdaptiveActionBarDefaults
import app.linkpoint.viewer.ui.components.AdaptiveActionItem
import app.linkpoint.viewer.ui.components.AdaptiveComposerInputBar
import app.linkpoint.viewer.ui.components.COMPACT_CHROME_MIN_BODY_HEIGHT_DP
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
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
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID

internal fun shouldUseCompactQuickTeleportIconButton(
    isCompactBar: Boolean,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = isCompactBar &&
    effectiveFontScale(fontScale, largeTypeEnabled) >= AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD

@Composable
private fun PlacesDrawerStargateAccent(effectiveTab: PlacesTab) {
    if (LocalLinkpointLayout.current.navChrome != NavChrome.STARGATE_COMMAND) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    StargateChevronTelemetryAccent(
        activeIndex = effectiveTab.ordinal % 7,
        accentColor = cs.primary,
        surfaceBackground = look.panelSurface,
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .testTag("places_drawer_stargate_chevron_accent"),
    )
}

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
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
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
    var qrLocationToShare by remember { mutableStateOf<Pair<String, String>?>(null) }
    val slurlFocusRequester = remember { FocusRequester() }
    var showCreateLandmarkDialog by remember { mutableStateOf(false) }
    var createNameInput by remember { mutableStateOf("") }
    var createDescInput by remember { mutableStateOf("") }
    var createPinToFavorites by remember { mutableStateOf(false) }
    var createTargetFolderId by remember { mutableStateOf<UUID?>(null) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderNameInput by remember { mutableStateOf("") }
    var newFolderParentId by remember { mutableStateOf<UUID?>(null) }
    var landmarkToMove by remember { mutableStateOf<Pair<InventoryItem, InventoryItem>?>(null) }
    var landmarkToEdit by remember { mutableStateOf<Pair<InventoryItem, InventoryItem>?>(null) }
    var landmarkToDelete by remember { mutableStateOf<Pair<InventoryItem, InventoryItem>?>(null) }
    var isMutatingLandmark by remember { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    LocalRecompositionObserver.current?.invoke("PlacesDrawer")
    val currentRegion by host.session.region.collectAsStateWithLifecycle()
    val currentParcel by host.session.parcel.collectAsStateWithLifecycle()
    val resolvedLandmarks by host.session.resolvedLandmarks.collectAsStateWithLifecycle()
    val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
    val mapBlocksFetchedAtMs by host.session.mapBlocksFetchedAtMs.collectAsStateWithLifecycle()
    val canSaveHere = PlacesUiLogic.canSaveLandmarkHere(isConnected, currentRegion?.name)
    val canTeleportHome = isConnected && canLocationTeleport && landmarkTeleportAllowed
    val hasTrashFolder = placesSnapshot.hasTrashFolder
    val landmarkTree = placesSnapshot.landmarkTree

    val homeSetSuccessMsg = stringResource(R.string.world_map_home_set_success)
    val homeSetFailedMsg = stringResource(R.string.world_map_home_set_failed)
    val createdMsg = stringResource(R.string.world_places_landmark_created)
    val createdPinnedMsg = stringResource(R.string.world_places_landmark_created_pinned)
    val createFailedMsg = stringResource(R.string.world_places_landmark_create_failed)
    val updatedMsg = stringResource(R.string.world_places_landmark_updated)
    val updateFailedMsg = stringResource(R.string.world_places_landmark_update_failed)
    val deletedMsg = stringResource(R.string.world_places_landmark_deleted)
    val deletedPermanentlyMsg = stringResource(R.string.world_places_landmark_deleted_permanently)
    val deleteFailedMsg = stringResource(R.string.world_places_landmark_delete_failed)
    val slurlCopiedMsg = stringResource(R.string.world_places_slurl_copied)
    val invalidSlurlMsg = stringResource(R.string.world_places_invalid_slurl)
    val pendingMsg = stringResource(R.string.world_places_landmark_pending)
    val unresolvedMsg = stringResource(R.string.world_places_landmark_unresolved)
    val readOnlyMsg = stringResource(R.string.world_places_landmark_readonly)
    val otherFoldersLabel = stringResource(R.string.world_places_folder_other)
    val defaultTourName = stringResource(R.string.hop_itinerary_default_name)
    val addedToTourTemplate = stringResource(R.string.hop_itinerary_added_stop_status)
    val activeGridScope = remember(activeGrid) { host.prefs.resolveGridScope(host.activeGridCacheKey.value) }

    fun addHistoryToTour(entry: TeleportHistoryEntry) {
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
        statusIsError = false
        statusMessage = String.format(addedToTourTemplate, entry.regionName, itinerary.name)
    }

    fun openCreateLandmarkDialog(
        pinDefault: Boolean,
        prefillName: String? = null,
        prefillDescription: String? = null,
    ) {
        if (prefillName != null) {
            createNameInput = prefillName.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH)
            createDescInput = prefillDescription.orEmpty().take(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH)
        } else {
            val regionName = currentRegion?.name?.takeIf { it.isNotBlank() } ?: return
            val currentPos = host.session.agentPosition.value
            val sx = currentPos?.x?.toInt() ?: 128
            val sy = currentPos?.y?.toInt() ?: 128
            val sz = currentPos?.z?.toInt() ?: 30
            createNameInput = PlacesUiLogic.defaultLandmarkName(
                regionName = regionName,
                parcelName = currentParcel?.name,
                x = sx,
                y = sy,
                z = sz,
            )
            createDescInput = ""
        }
        createPinToFavorites = pinDefault
        createTargetFolderId = landmarkTree.rootFolderId ?: landmarkTree.destinationFolders.firstOrNull()?.folderId
        showCreateLandmarkDialog = true
    }

    fun requestMoveLandmark(item: InventoryItem) {
        val inv = host.session.inventory.value
        if (!PlacesUiLogic.canMutateLandmark(item, inv)) {
            statusIsError = true
            statusMessage = readOnlyMsg
            return
        }
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        landmarkToMove = item to target
    }

    fun copyHistorySlurl(entry: TeleportHistoryEntry) {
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
            statusIsError = true
            statusMessage = unresolvedMsg
            return
        }
        scope.launch {
            clipboard.setClipEntry(ClipData.newPlainText(entry.regionName, slurl).toClipEntry())
        }
        statusIsError = false
        statusMessage = slurlCopiedMsg
    }

    suspend fun resolveLandmarkLocation(item: InventoryItem): ResolvedLandmarkDestination? = PlacesUiLogic.resolveLandmarkDestination(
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
            statusIsError = false
            statusMessage = String.format(addedToTourTemplate, item.name.ifBlank { dest.region }, itinerary.name)
            return
        }
        scope.launch {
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
                statusIsError = false
                statusMessage = String.format(addedToTourTemplate, item.name.ifBlank { dest.region }, itinerary.name)
            } else {
                statusIsError = true
                statusMessage = if (PlacesUiLogic.isPendingResolution(cached)) pendingMsg else unresolvedMsg
            }
        }
    }

    fun copyLandmarkSlurl(item: InventoryItem) {
        val inv = host.session.inventory.value
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        val cached = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id]
        val immediate = PlacesUiLogic.formatLandmarkSlurl(cached, fallbackItem = null)
        if (immediate != null) {
            scope.launch {
                clipboard.setClipEntry(
                    ClipData.newPlainText("SLurl", immediate.second).toClipEntry(),
                )
            }
            statusIsError = false
            statusMessage = slurlCopiedMsg
            return
        }
        scope.launch {
            val resolved = resolveLandmarkLocation(item)
            if (resolved != null) {
                clipboard.setClipEntry(
                    ClipData.newPlainText("SLurl", resolved.slurl).toClipEntry(),
                )
                statusIsError = false
                statusMessage = slurlCopiedMsg
            } else {
                statusIsError = true
                statusMessage = if (PlacesUiLogic.isPendingResolution(cached)) pendingMsg else unresolvedMsg
            }
        }
    }

    fun shareLandmarkSlurl(item: InventoryItem) {
        val inv = host.session.inventory.value
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        val cached = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id]
        val immediate = PlacesUiLogic.formatLandmarkSlurl(cached, fallbackItem = null)
        if (immediate != null) {
            statusMessage = null
            qrLocationToShare = immediate
            return
        }
        scope.launch {
            val resolved = resolveLandmarkLocation(item)
            if (resolved != null) {
                statusMessage = null
                qrLocationToShare = resolved.destination.toDisplayLabel() to resolved.slurl
            } else {
                statusIsError = true
                statusMessage = if (PlacesUiLogic.isPendingResolution(cached)) pendingMsg else unresolvedMsg
            }
        }
    }

    fun previewLandmarkOnMap(item: InventoryItem) {
        val inv = host.session.inventory.value
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        val cached = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id]
        val cachedRegion = cached?.regionName?.takeIf { it.isNotBlank() }
        if (cachedRegion != null) {
            statusMessage = null
            host.previewRegionOnMap(cachedRegion)
            return
        }
        scope.launch {
            val resolved = resolveLandmarkLocation(item)
            if (resolved != null) {
                statusMessage = null
                host.previewRegionOnMap(resolved.destination.region)
            } else {
                statusIsError = true
                statusMessage = if (PlacesUiLogic.isPendingResolution(cached)) pendingMsg else unresolvedMsg
            }
        }
    }

    fun requestEditLandmark(item: InventoryItem) {
        val inv = host.session.inventory.value
        if (!PlacesUiLogic.canMutateLandmark(item, inv)) {
            statusIsError = true
            statusMessage = readOnlyMsg
            return
        }
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        landmarkToEdit = item to target
    }

    fun requestDeleteLandmark(item: InventoryItem) {
        val inv = host.session.inventory.value
        if (!PlacesUiLogic.canMutateLandmark(item, inv)) {
            statusIsError = true
            statusMessage = readOnlyMsg
            return
        }
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        landmarkToDelete = item to target
    }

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
                    onCreateLandmarkHere = {
                        openCreateLandmarkDialog(pinDefault = selectedTab == PlacesTab.FAVORITES)
                    },
                    onShareCurrentQr = { regionName ->
                        val currentPos = host.session.agentPosition.value
                        val sx = currentPos?.x?.toInt() ?: 128
                        val sy = currentPos?.y?.toInt() ?: 128
                        val sz = currentPos?.z?.toInt() ?: 30
                        val slurl = PairingPayloadCodec.encodeSlurl(regionName, sx, sy, sz)
                        if (slurl != null) {
                            qrLocationToShare = "$regionName ($sx, $sy, $sz)" to slurl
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
            modifier = panelModifier.movableFocusPreserving(placesPanelFocusController),
        ) {
            PlacesDrawerStargateAccent(effectiveTab)
            val placesQuickHeaderContent: @Composable () -> Unit = {
                PlacesQuickHeaderContent(
                    host = host,
                    isCompactHeight = isCompactHeight,
                    isConnected = isConnected,
                    statusMessage = statusMessage,
                    statusIsError = statusIsError,
                    currentRegion = currentRegion,
                    canTeleportHome = canTeleportHome,
                    canSaveHere = canSaveHere,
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
                        onFavoritesReorderModeChange = { favoritesReorderMode = it },
                        tileView = placesTileView,
                        onToggleTileView = onTogglePlacesTileView,
                        isConnected = isConnected,
                        landmarkTeleportAllowed = landmarkTeleportAllowed,
                        isMutatingLandmark = isMutatingLandmark,
                        hasDestinationFolders = landmarkTree.destinationFolders.isNotEmpty(),
                        disconnectedMsg = disconnectedMsg,
                        onStatusError = { msg ->
                            statusIsError = true
                            statusMessage = msg
                        },
                        onDismiss = onDismiss,
                        onCopySlurl = ::copyLandmarkSlurl,
                        onShareSlurl = ::shareLandmarkSlurl,
                        onPreviewOnMap = ::previewLandmarkOnMap,
                        onEdit = ::requestEditLandmark,
                        onMove = ::requestMoveLandmark,
                        onDelete = ::requestDeleteLandmark,
                        headerContent = placesQuickHeaderContent,
                        onAddToTour = ::addLandmarkToTour,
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
                        onLandmarkFilterChange = { landmarkFilter = it },
                        filteredLandmarks = filteredLandmarks,
                        flattenedLandmarkRows = flattenedLandmarkRows,
                        expandedLandmarkFolderIds = expandedLandmarkFolderIds,
                        onExpandedLandmarkFolderIdsChange = { expandedLandmarkFolderIds = it },
                        otherFoldersExpanded = otherFoldersExpanded,
                        onOtherFoldersExpandedChange = { otherFoldersExpanded = it },
                        otherFoldersLabel = otherFoldersLabel,
                        tileView = placesTileView,
                        onToggleTileView = onTogglePlacesTileView,
                        isConnected = isConnected,
                        landmarkTeleportAllowed = landmarkTeleportAllowed,
                        isMutatingLandmark = isMutatingLandmark,
                        disconnectedMsg = disconnectedMsg,
                        onStatusError = { msg ->
                            statusIsError = true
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
                        onCopySlurl = ::copyLandmarkSlurl,
                        onShareSlurl = ::shareLandmarkSlurl,
                        onPreviewOnMap = ::previewLandmarkOnMap,
                        onEdit = ::requestEditLandmark,
                        onMove = ::requestMoveLandmark,
                        onDelete = ::requestDeleteLandmark,
                        headerContent = placesQuickHeaderContent,
                        onAddToTour = ::addLandmarkToTour,
                    )
                }

                PlacesTab.HISTORY -> {
                    PlacesHistoryTabContent(
                        host = host,
                        recentLocations = recentLocations,
                        mapBlocks = mapBlocks,
                        mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
                        historySearchQuery = historySearchQuery,
                        onHistorySearchQueryChange = { historySearchQuery = it },
                        historySections = historySections,
                        canLocationTeleport = canLocationTeleport,
                        canSaveHere = canSaveHere,
                        onDismiss = onDismiss,
                        onCopyHistorySlurl = ::copyHistorySlurl,
                        onSaveHistoryAsLandmark = { entry ->
                            val sx = entry.x.toInt()
                            val sy = entry.y.toInt()
                            val sz = entry.z.toInt()
                            val label = "${entry.regionName} ($sx, $sy, $sz)"
                            openCreateLandmarkDialog(
                                pinDefault = false,
                                prefillName = label,
                                prefillDescription = label,
                            )
                        },
                        onShareHistoryQr = { label, slurl ->
                            qrLocationToShare = label to slurl
                        },
                        headerContent = placesQuickHeaderContent,
                        onAddHistoryToTour = ::addHistoryToTour,
                    )
                }

                PlacesTab.DESTINATIONS -> {
                    PlacesDestinationsTabContent(
                        host = host,
                        activeGrid = activeGrid,
                        destinationsUrl = destinationsUrl,
                        destinationsExpanded = destinationsExpanded,
                        onToggleDestinationsExpanded = { destinationsExpanded = !destinationsExpanded },
                        destinationsReloadNonce = destinationsReloadNonce,
                        onReloadDestinations = { destinationsReloadNonce++ },
                        slurlFocusRequester = slurlFocusRequester,
                        onDismiss = onDismiss,
                        isCompactHeight = isCompactHeight,
                        headerContent = placesQuickHeaderContent,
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
                        onStatusMessage = { msg, isErr ->
                            statusIsError = isErr
                            statusMessage = msg
                        },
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
                        onStatusMessage = { msg, isErr ->
                            statusMessage = msg
                            statusIsError = isErr
                        },
                    )
                }
            }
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
        isMutatingLandmark = isMutatingLandmark,
        showCreateLandmarkDialog = showCreateLandmarkDialog,
        createNameInput = createNameInput,
        createDescInput = createDescInput,
        createPinToFavorites = createPinToFavorites,
        createTargetFolderId = createTargetFolderId,
        showCreateFolderDialog = showCreateFolderDialog,
        newFolderNameInput = newFolderNameInput,
        newFolderParentId = newFolderParentId,
        landmarkToMove = landmarkToMove,
        landmarkToEdit = landmarkToEdit,
        landmarkToDelete = landmarkToDelete,
        qrLocationToShare = qrLocationToShare,
        disconnectedMsg = disconnectedMsg,
        createdMsg = createdMsg,
        createdPinnedMsg = createdPinnedMsg,
        createFailedMsg = createFailedMsg,
        updatedMsg = updatedMsg,
        updateFailedMsg = updateFailedMsg,
        deletedMsg = deletedMsg,
        deletedPermanentlyMsg = deletedPermanentlyMsg,
        deleteFailedMsg = deleteFailedMsg,
        onCreateNameChange = { createNameInput = it },
        onCreateDescChange = { createDescInput = it },
        onCreatePinChange = { createPinToFavorites = it },
        onCreateTargetFolderChange = { createTargetFolderId = it },
        onDismissCreateLandmark = { showCreateLandmarkDialog = false },
        onNewFolderNameChange = { newFolderNameInput = it },
        onNewFolderParentChange = { newFolderParentId = it },
        onDismissCreateFolder = { showCreateFolderDialog = false },
        onDismissMoveLandmark = { landmarkToMove = null },
        onDismissEditLandmark = { landmarkToEdit = null },
        onDismissDeleteLandmark = { landmarkToDelete = null },
        onDismissQrShare = { qrLocationToShare = null },
        onMutatingLandmarkChange = { isMutatingLandmark = it },
        onFolderExpanded = { folderId ->
            expandedLandmarkFolderIds = expandedLandmarkFolderIds + folderId
        },
        onStatus = { isError, msg ->
            statusIsError = isError
            statusMessage = msg
        },
    )
}

@Composable
private fun PlacesQuickHeaderContent(
    host: ViewerHost,
    isCompactHeight: Boolean,
    isConnected: Boolean,
    statusMessage: String?,
    statusIsError: Boolean,
    currentRegion: app.linkpoint.core.model.RegionInfo?,
    canTeleportHome: Boolean,
    canSaveHere: Boolean,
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
            canTeleportHome = canTeleportHome,
            canSetHome = canSaveHere,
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
                    onStatus(!ok, if (ok) homeSetSuccessMsg else homeSetFailedMsg)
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
                onStatus(false, String.format(addedToTourTemplate, parsed.region, itinerary.name))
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
    isMutatingLandmark: Boolean,
    showCreateLandmarkDialog: Boolean,
    createNameInput: String,
    createDescInput: String,
    createPinToFavorites: Boolean,
    createTargetFolderId: UUID?,
    showCreateFolderDialog: Boolean,
    newFolderNameInput: String,
    newFolderParentId: UUID?,
    landmarkToMove: Pair<InventoryItem, InventoryItem>?,
    landmarkToEdit: Pair<InventoryItem, InventoryItem>?,
    landmarkToDelete: Pair<InventoryItem, InventoryItem>?,
    qrLocationToShare: Pair<String, String>?,
    disconnectedMsg: String,
    createdMsg: String,
    createdPinnedMsg: String,
    createFailedMsg: String,
    updatedMsg: String,
    updateFailedMsg: String,
    deletedMsg: String,
    deletedPermanentlyMsg: String,
    deleteFailedMsg: String,
    onCreateNameChange: (String) -> Unit,
    onCreateDescChange: (String) -> Unit,
    onCreatePinChange: (Boolean) -> Unit,
    onCreateTargetFolderChange: (UUID?) -> Unit,
    onDismissCreateLandmark: () -> Unit,
    onNewFolderNameChange: (String) -> Unit,
    onNewFolderParentChange: (UUID?) -> Unit,
    onDismissCreateFolder: () -> Unit,
    onDismissMoveLandmark: () -> Unit,
    onDismissEditLandmark: () -> Unit,
    onDismissDeleteLandmark: () -> Unit,
    onDismissQrShare: () -> Unit,
    onMutatingLandmarkChange: (Boolean) -> Unit,
    onFolderExpanded: (UUID) -> Unit,
    onStatus: (isError: Boolean, msg: String) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    if (showCreateLandmarkDialog) {
        PlacesCreateLandmarkDialog(
            host = host,
            landmarkTree = landmarkTree,
            isConnected = isConnected,
            createNameInput = createNameInput,
            onCreateNameChange = onCreateNameChange,
            createDescInput = createDescInput,
            onCreateDescChange = onCreateDescChange,
            createPinToFavorites = createPinToFavorites,
            onCreatePinChange = onCreatePinChange,
            createTargetFolderId = createTargetFolderId,
            onCreateTargetFolderChange = onCreateTargetFolderChange,
            disconnectedMsg = disconnectedMsg,
            createdMsg = createdMsg,
            createdPinnedMsg = createdPinnedMsg,
            createFailedMsg = createFailedMsg,
            onDismiss = onDismissCreateLandmark,
            onFolderExpanded = onFolderExpanded,
            onStatus = onStatus,
        )
    }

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

    landmarkToEdit?.let { (displayItem, targetItem) ->
        EditLandmarkDialog(
            initialName = targetItem.name,
            initialDescription = targetItem.description,
            enabled = isConnected && !isMutatingLandmark,
            nameInputModifier = Modifier.worldTextInputFocus(host.worldInput),
            descriptionInputModifier = Modifier.worldTextInputFocus(host.worldInput),
            onDismiss = onDismissEditLandmark,
            onSave = { newName, newDescription ->
                val cleanName = PlacesUiLogic.sanitizeLandmarkName(newName)
                val cleanDesc = PlacesUiLogic.sanitizeLandmarkDescription(newDescription)
                if (cleanName.isEmpty()) return@EditLandmarkDialog
                val _ = runConnectedSessionAction(
                    session = host.session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { msg -> onStatus(true, msg) },
                ) {
                    onMutatingLandmarkChange(true)
                    onDismissEditLandmark()
                    scope.launch {
                        try {
                            if (cleanDesc == targetItem.description) {
                                host.session.renameInventoryItemAsync(targetItem.id, cleanName)
                            } else {
                                val _ = host.session.updateInventoryItemPropertiesAsync(
                                    itemId = targetItem.id,
                                    update = InventoryItemPropertiesUpdate(
                                        name = cleanName,
                                        description = cleanDesc,
                                    ),
                                )
                            }
                            if (displayItem.id != targetItem.id && cleanName != displayItem.name) {
                                try {
                                    host.session.renameInventoryItemAsync(displayItem.id, cleanName)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // Link rename is best-effort after target update succeeds.
                                }
                            }
                            onStatus(false, updatedMsg)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            onStatus(
                                true,
                                e.toUserFacingError(
                                    context = context,
                                    fallbackMessage = updateFailedMsg,
                                    logTag = "PlacesDrawer",
                                ),
                            )
                        } finally {
                            onMutatingLandmarkChange(false)
                        }
                    }
                }
            },
        )
    }

    landmarkToDelete?.let { (displayItem, targetItem) ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_places_delete_landmark_title),
            message = if (hasTrashFolder) {
                stringResource(R.string.world_places_delete_landmark_message, targetItem.name)
            } else {
                stringResource(R.string.world_places_delete_landmark_permanent_message, targetItem.name)
            },
            confirmLabel = stringResource(R.string.world_places_action_delete),
            confirmTestTag = "places_delete_landmark_confirm",
            dismissTestTag = "places_delete_landmark_dismiss",
            onDismiss = onDismissDeleteLandmark,
            onConfirm = {
                val _ = runConnectedSessionAction(
                    session = host.session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { msg -> onStatus(true, msg) },
                ) {
                    onMutatingLandmarkChange(true)
                    onDismissDeleteLandmark()
                    scope.launch {
                        try {
                            val useTrash = host.session.trashFolderId() != null
                            if (useTrash) {
                                host.session.trashInventoryItemAsync(targetItem.id)
                            } else {
                                host.session.removeInventoryItemAsync(targetItem.id)
                            }
                            if (displayItem.id != targetItem.id) {
                                try {
                                    host.session.unpinLandmarkFromFavorites(displayItem.id)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // Best-effort cleanup of the Favorites link after deleting target.
                                }
                            }
                            onStatus(false, if (useTrash) deletedMsg else deletedPermanentlyMsg)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            onStatus(
                                true,
                                e.toUserFacingError(
                                    context = context,
                                    fallbackMessage = deleteFailedMsg,
                                    logTag = "PlacesDrawer",
                                ),
                            )
                        } finally {
                            onMutatingLandmarkChange(false)
                        }
                    }
                }
            },
        )
    }

    qrLocationToShare?.let { (displayLabel, slurl) ->
        QrPairingSheet(
            title = stringResource(R.string.qr_sheet_title_slurl),
            qrPayload = slurl,
            summaryRows = listOf(
                QrSummaryRow(stringResource(R.string.qr_summary_destination), displayLabel),
                QrSummaryRow(stringResource(R.string.qr_summary_slurl), slurl),
            ),
            isSensitive = false,
            copyActionLabel = stringResource(R.string.qr_copy_slurl),
            onCopyClick = {
                scope.launch {
                    clipboard.setClipEntry(
                        ClipData.newPlainText("SLurl", slurl).toClipEntry(),
                    )
                }
            },
            onDismiss = onDismissQrShare,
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
            contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: ThemedToolPanel applies inner panel padding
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
