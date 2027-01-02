package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.LandmarkFolderTree
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PlacesInventorySnapshot
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopTourShareCodec
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.HopItineraryUiState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.RegionTrackerUiState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal data class PlacesDrawerStrings(
    val placesTitle: String,
    val disconnectedMsg: String,
    val homeSetSuccessMsg: String,
    val homeSetFailedMsg: String,
    val slurlCopiedMsg: String,
    val invalidSlurlMsg: String,
    val pendingMsg: String,
    val unresolvedMsg: String,
    val readOnlyMsg: String,
    val otherFoldersLabel: String,
    val defaultTourName: String,
    val addedToTourTemplate: String,
)

internal class PlacesDrawerState(
    val host: ViewerHost,
    private val scope: CoroutineScope,
    private val clipboard: Clipboard,
    val slurlFocusRequester: FocusRequester,
    val landmarkDialogs: LandmarkDialogsState,
    selectedTabState: MutableState<PlacesTab>,
    destinationsExpandedState: MutableState<Boolean>,
    slurlInputState: MutableState<String>,
    destinationsReloadNonceState: MutableIntState,
    landmarkFilterState: MutableState<String>,
    historySearchQueryState: MutableState<String>,
    favoritesReorderModeState: MutableState<Boolean>,
    localCollapsedState: MutableState<Boolean>,
) {
    var selectedTab by selectedTabState
    var destinationsExpanded by destinationsExpandedState
    var slurlInput by slurlInputState
    var slurlError by mutableStateOf<String?>(null)
    var destinationsReloadNonce by destinationsReloadNonceState
    var landmarkFilter by landmarkFilterState
    var historySearchQuery by historySearchQueryState
    var favoritesReorderMode by favoritesReorderModeState
    var expandedLandmarkFolderIds by mutableStateOf<Set<UUID>>(emptySet())
    var otherFoldersExpanded by mutableStateOf(false)
    var statusMessage by mutableStateOf<String?>(null)
    var statusIsError by mutableStateOf(true)
    var showCreateFolderDialog by mutableStateOf(false)
    var newFolderNameInput by mutableStateOf("")
    var newFolderParentId by mutableStateOf<UUID?>(null)
    var landmarkToMove by mutableStateOf<Pair<InventoryItem, InventoryItem>?>(null)
    var localCollapsed by localCollapsedState

    internal var activeLocale: Locale = LocaleFormatters.defaultLocale()
    internal var activeGridScope: String = ""
    internal var hideLocation: Boolean = false
    internal var currentRegion: RegionInfo? = null
    internal var currentParcel: ParcelInfo? = null
    internal var resolvedLandmarks: Map<UUID, ResolvedLandmark> = emptyMap()
    internal var mapBlocks: Map<Pair<Int, Int>, MapBlockInfo> = emptyMap()
    internal var landmarkTree: LandmarkFolderTree = LandmarkFolderTree(rootFolderId = null)
    internal lateinit var strings: PlacesDrawerStrings

    fun setStatus(isError: Boolean, message: String?) {
        statusIsError = isError
        statusMessage = message
    }

    fun selectTab(tab: PlacesTab) {
        selectedTab = tab
        host.placesDrawerTab.value = tab
    }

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
            defaultItineraryName = strings.defaultTourName,
        )
        statusIsError = false
        statusMessage = LocaleFormatters.format(
            strings.addedToTourTemplate,
            entry.regionName,
            itinerary.name,
            locale = activeLocale,
        )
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
            statusIsError = true
            statusMessage = strings.readOnlyMsg
            return
        }
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        landmarkToMove = item to target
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
            statusIsError = true
            statusMessage = strings.unresolvedMsg
            return
        }
        scope.launch {
            clipboard.setClipEntry(ClipData.newPlainText(entry.regionName, slurl).toClipEntry())
        }
        statusIsError = false
        statusMessage = strings.slurlCopiedMsg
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
                defaultItineraryName = strings.defaultTourName,
            )
            statusIsError = false
            statusMessage = LocaleFormatters.format(
                strings.addedToTourTemplate,
                item.name.ifBlank { dest.region },
                itinerary.name,
                locale = activeLocale,
            )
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
                    defaultItineraryName = strings.defaultTourName,
                )
                statusIsError = false
                statusMessage = LocaleFormatters.format(
                    strings.addedToTourTemplate,
                    item.name.ifBlank { dest.region },
                    itinerary.name,
                    locale = activeLocale,
                )
            } else {
                statusIsError = true
                statusMessage = if (PlacesUiLogic.isPendingResolution(cached)) {
                    strings.pendingMsg
                } else {
                    strings.unresolvedMsg
                }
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
            statusMessage = strings.slurlCopiedMsg
            return
        }
        scope.launch {
            val resolved = resolveLandmarkLocation(item)
            if (resolved != null) {
                clipboard.setClipEntry(
                    ClipData.newPlainText("SLurl", resolved.slurl).toClipEntry(),
                )
                statusIsError = false
                statusMessage = strings.slurlCopiedMsg
            } else {
                statusIsError = true
                statusMessage = if (PlacesUiLogic.isPendingResolution(cached)) {
                    strings.pendingMsg
                } else {
                    strings.unresolvedMsg
                }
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
            landmarkDialogs.qrLocationToShare = immediate
            return
        }
        scope.launch {
            val resolved = resolveLandmarkLocation(item)
            if (resolved != null) {
                statusMessage = null
                landmarkDialogs.qrLocationToShare = resolved.destination.toDisplayLabel() to resolved.slurl
            } else {
                statusIsError = true
                statusMessage = if (PlacesUiLogic.isPendingResolution(cached)) {
                    strings.pendingMsg
                } else {
                    strings.unresolvedMsg
                }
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
                statusMessage = if (PlacesUiLogic.isPendingResolution(cached)) {
                    strings.pendingMsg
                } else {
                    strings.unresolvedMsg
                }
            }
        }
    }

    fun requestEditLandmark(item: InventoryItem) {
        val inv = host.session.inventory.value
        if (!PlacesUiLogic.canMutateLandmark(item, inv)) {
            statusIsError = true
            statusMessage = strings.readOnlyMsg
            return
        }
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        landmarkDialogs.landmarkToEdit = item to target
    }

    fun requestDeleteLandmark(item: InventoryItem) {
        val inv = host.session.inventory.value
        if (!PlacesUiLogic.canMutateLandmark(item, inv)) {
            statusIsError = true
            statusMessage = strings.readOnlyMsg
            return
        }
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        landmarkDialogs.landmarkToDelete = item to target
    }
}

internal data class PlacesDrawerSnapshot(
    val state: PlacesDrawerState,
    val strings: PlacesDrawerStrings,
    val isConnected: Boolean,
    val favorites: List<InventoryItem>,
    val allLandmarks: List<InventoryItem>,
    val placesSnapshot: PlacesInventorySnapshot,
    val recentLocations: List<TeleportHistoryEntry>,
    val teleportHistory: TeleportHistoryState,
    val showFavoritesBar: Boolean,
    val hideLocation: Boolean,
    val landmarkTeleportAllowed: Boolean,
    val canLocationTeleport: Boolean,
    val activeGrid: Grid,
    val activeGridScope: String,
    val hopItineraryState: HopItineraryUiState,
    val regionTrackerState: RegionTrackerUiState,
    val destinationsUrl: String?,
    val currentRegion: RegionInfo?,
    val resolvedLandmarks: Map<UUID, ResolvedLandmark>,
    val mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    val mapBlocksFetchedAtMs: Long,
    val canSaveHere: Boolean,
    val canSetHome: Boolean,
    val canTeleportHome: Boolean,
    val hasTrashFolder: Boolean,
    val landmarkTree: LandmarkFolderTree,
    val effectiveTab: PlacesTab,
    val isFullWidth: Boolean,
    val collapsed: Boolean,
    val toggleCollapsed: () -> Unit,
    val filteredLandmarks: List<InventoryItem>,
    val flattenedLandmarkRows: List<LandmarkTreeDisplayRow>,
    val historySections: List<HistoryDateSection>,
    val isCompactHeight: Boolean,
    val placesTileView: Boolean,
    val onTogglePlacesTileView: () -> Unit,
    val drawerMaxWidth: Dp,
    val isWideTileViewActive: Boolean,
    val placesWidthPolicy: PanelContentWidthPolicy,
)

@Composable
internal fun rememberPlacesDrawerSnapshot(
    host: ViewerHost,
    collapsedOverride: Boolean?,
    onToggleCollapsedOverride: (() -> Unit)?,
    onDestinationsExpandedChanged: ((Boolean) -> Unit)?,
): PlacesDrawerSnapshot {
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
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
    val selectedTabState = rememberSaveable { mutableStateOf(requestedTab) }
    val destinationsExpandedState = rememberSaveable { mutableStateOf(false) }
    val slurlInputState = rememberSaveable { mutableStateOf("") }
    val destinationsReloadNonceState = remember { mutableIntStateOf(0) }
    val landmarkFilterState = rememberSaveable { mutableStateOf("") }
    val historySearchQueryState = rememberSaveable { mutableStateOf("") }
    val favoritesReorderModeState = rememberSaveable { mutableStateOf(false) }
    val localCollapsedState = rememberSaveable { mutableStateOf(false) }
    val slurlFocusRequester = remember { FocusRequester() }
    val landmarkDialogs = rememberLandmarkDialogsState()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    val state = remember(host, scope, clipboard, slurlFocusRequester, landmarkDialogs) {
        PlacesDrawerState(
            host = host,
            scope = scope,
            clipboard = clipboard,
            slurlFocusRequester = slurlFocusRequester,
            landmarkDialogs = landmarkDialogs,
            selectedTabState = selectedTabState,
            destinationsExpandedState = destinationsExpandedState,
            slurlInputState = slurlInputState,
            destinationsReloadNonceState = destinationsReloadNonceState,
            landmarkFilterState = landmarkFilterState,
            historySearchQueryState = historySearchQueryState,
            favoritesReorderModeState = favoritesReorderModeState,
            localCollapsedState = localCollapsedState,
        )
    }

    val currentRegion by host.session.region.collectAsStateWithLifecycle()
    val currentParcel by host.session.parcel.collectAsStateWithLifecycle()
    val resolvedLandmarks by host.session.resolvedLandmarks.collectAsStateWithLifecycle()
    val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
    val mapBlocksFetchedAtMs by host.session.mapBlocksFetchedAtMs.collectAsStateWithLifecycle()
    val canSaveHere = PlacesUiLogic.canSaveLandmarkHere(isConnected, currentRegion?.name, hideLocation = hideLocation)
    val canSetHome = PlacesUiLogic.canSaveLandmarkHere(isConnected, currentRegion?.name, hideLocation = hideLocation)
    val canTeleportHome = isConnected && canLocationTeleport && landmarkTeleportAllowed
    val hasTrashFolder = placesSnapshot.hasTrashFolder
    val landmarkTree = placesSnapshot.landmarkTree

    val strings = PlacesDrawerStrings(
        placesTitle = stringResource(FeatureWorldToolsR.string.world_map_places),
        disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable),
        homeSetSuccessMsg = stringResource(FeatureWorldToolsR.string.world_map_home_set_success),
        homeSetFailedMsg = stringResource(FeatureWorldToolsR.string.world_map_home_set_failed),
        slurlCopiedMsg = stringResource(FeatureInventoryR.string.world_places_slurl_copied),
        invalidSlurlMsg = stringResource(R.string.world_places_invalid_slurl),
        pendingMsg = stringResource(R.string.world_places_landmark_pending),
        unresolvedMsg = stringResource(UiComponentsR.string.world_places_landmark_unresolved),
        readOnlyMsg = stringResource(FeatureWorldToolsR.string.world_places_landmark_readonly),
        otherFoldersLabel = stringResource(R.string.world_places_folder_other),
        defaultTourName = stringResource(R.string.hop_itinerary_default_name),
        addedToTourTemplate = stringResource(R.string.hop_itinerary_added_stop_status),
    )
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val activeGridScope = remember(activeGrid) { host.prefs.resolveGridScope(host.activeGridCacheKey.value) }

    state.activeLocale = activeLocale
    state.activeGridScope = activeGridScope
    state.hideLocation = hideLocation
    state.currentRegion = currentRegion
    state.currentParcel = currentParcel
    state.resolvedLandmarks = resolvedLandmarks
    state.mapBlocks = mapBlocks
    state.landmarkTree = landmarkTree
    state.strings = strings

    LaunchedEffect(hideLocation) {
        if (hideLocation) {
            landmarkDialogs.dismissCreate()
            landmarkDialogs.qrLocationToShare = null
        }
    }

    val effectiveTab = PlacesUiLogic.resolveSelectedTab(state.selectedTab, destinationsUrl)
    val isFullWidth = effectiveTab == PlacesTab.DESTINATIONS && state.destinationsExpanded
    val currentOnDestinationsExpandedChanged by rememberUpdatedState(onDestinationsExpandedChanged)
    LaunchedEffect(isFullWidth) {
        currentOnDestinationsExpandedChanged?.invoke(isFullWidth)
    }
    DisposableEffect(Unit) {
        onDispose {
            currentOnDestinationsExpandedChanged?.invoke(false)
        }
    }
    val collapsed = collapsedOverride ?: state.localCollapsed
    val toggleCollapsed: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            state.localCollapsed = !state.localCollapsed
        }
    }
    LaunchedEffect(requestedTab) {
        state.selectedTab = requestedTab
    }

    LaunchedEffect(isConnected) {
        if (isConnected) {
            state.statusMessage = null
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

    val filteredLandmarks = remember(allLandmarks, state.landmarkFilter) {
        PlacesUiLogic.filterLandmarks(allLandmarks, state.landmarkFilter)
    }
    val flattenedLandmarkRows = remember(landmarkTree, state.expandedLandmarkFolderIds, state.otherFoldersExpanded) {
        PlacesUiLogic.flattenLandmarkTreeForDisplay(
            tree = landmarkTree,
            expandedFolderIds = state.expandedLandmarkFolderIds,
            otherExpanded = state.otherFoldersExpanded,
        )
    }
    val filteredHistory = remember(recentLocations, state.historySearchQuery) {
        PlacesUiLogic.filterHistory(recentLocations, state.historySearchQuery)
    }
    val historySections = remember(filteredHistory) {
        PlacesUiLogic.groupHistoryByDate(filteredHistory)
    }

    val isCompactHeight = LocalWindowLayoutClass.current.isCompactHeight
    val (placesTileView, onTogglePlacesTileView, drawerMaxWidth, isWideTileViewActive) = rememberPlacesTileViewState(
        host,
        effectiveTab,
        state.favoritesReorderMode,
    )
    val placesWidthPolicy = when {
        isFullWidth -> PanelContentWidthPolicy.FULL_WORKSPACE
        isWideTileViewActive -> PanelContentWidthPolicy.WIDE_GRID
        else -> PanelContentWidthPolicy.READING
    }

    return PlacesDrawerSnapshot(
        state = state,
        strings = strings,
        isConnected = isConnected,
        favorites = favorites,
        allLandmarks = allLandmarks,
        placesSnapshot = placesSnapshot,
        recentLocations = recentLocations,
        teleportHistory = teleportHistory,
        showFavoritesBar = showFavoritesBar,
        hideLocation = hideLocation,
        landmarkTeleportAllowed = landmarkTeleportAllowed,
        canLocationTeleport = canLocationTeleport,
        activeGrid = activeGrid,
        activeGridScope = activeGridScope,
        hopItineraryState = hopItineraryState,
        regionTrackerState = regionTrackerState,
        destinationsUrl = destinationsUrl,
        currentRegion = currentRegion,
        resolvedLandmarks = resolvedLandmarks,
        mapBlocks = mapBlocks,
        mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
        canSaveHere = canSaveHere,
        canSetHome = canSetHome,
        canTeleportHome = canTeleportHome,
        hasTrashFolder = hasTrashFolder,
        landmarkTree = landmarkTree,
        effectiveTab = effectiveTab,
        isFullWidth = isFullWidth,
        collapsed = collapsed,
        toggleCollapsed = toggleCollapsed,
        filteredLandmarks = filteredLandmarks,
        flattenedLandmarkRows = flattenedLandmarkRows,
        historySections = historySections,
        isCompactHeight = isCompactHeight,
        placesTileView = placesTileView,
        onTogglePlacesTileView = onTogglePlacesTileView,
        drawerMaxWidth = drawerMaxWidth,
        isWideTileViewActive = isWideTileViewActive,
        placesWidthPolicy = placesWidthPolicy,
    )
}
