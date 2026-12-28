package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.model.LandmarkDestinationFolder
import app.linkpoint.core.model.LandmarkFolderTree
import app.linkpoint.core.model.PlacesInventorySnapshot
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopTourShareCodec
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.ResolvedLandmark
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
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveComposerInputBar
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.COMPACT_CHROME_MIN_BODY_HEIGHT_DP
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalPanelHeaderFocusRequester
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.PredictiveBackDefaults
import app.linkpoint.viewer.ui.components.PredictiveBackDrawerContainer
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.StatePrimitivesDefaults
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.linkpointExpandableSemantics
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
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
import androidx.compose.foundation.lazy.grid.items as gridItems

@Composable
internal fun ColumnScope.PlacesFavoritesTabContent(
    host: ViewerHost,
    placesSnapshot: PlacesInventorySnapshot,
    favorites: List<InventoryItem>,
    resolvedLandmarks: Map<UUID, ResolvedLandmark>,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksFetchedAtMs: Long,
    showFavoritesBar: Boolean,
    favoritesReorderMode: Boolean,
    onFavoritesReorderModeChange: (Boolean) -> Unit,
    tileView: Boolean,
    onToggleTileView: () -> Unit,
    isConnected: Boolean,
    landmarkTeleportAllowed: Boolean,
    isMutatingLandmark: Boolean,
    hasDestinationFolders: Boolean,
    disconnectedMsg: String,
    onStatusError: (String) -> Unit,
    onDismiss: () -> Unit,
    onCopySlurl: (InventoryItem) -> Unit,
    onShareSlurl: (InventoryItem) -> Unit,
    onPreviewOnMap: (InventoryItem) -> Unit,
    onEdit: (InventoryItem) -> Unit,
    onMove: (InventoryItem) -> Unit,
    onDelete: (InventoryItem) -> Unit,
    headerContent: @Composable () -> Unit,
    onAddToTour: (InventoryItem) -> Unit = {},
) {
    val showTileGrid = tileView && !favoritesReorderMode
    val controlsRow: @Composable () -> Unit = {
        AdaptiveContentActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = 8.dp,
            content = {
                ThemedSwitchRow(
                    title = stringResource(R.string.world_places_favorites_bar_toggle),
                    checked = showFavoritesBar,
                    onCheckedChange = { host.setShowFavoritesBar(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("places_favorites_bar_switch"),
                )
            },
            actions = {
                ThemedChip(
                    label = stringResource(
                        if (showTileGrid) R.string.world_places_view_mode_list else R.string.world_places_view_mode_tiles,
                    ),
                    icon = if (showTileGrid) Icons.AutoMirrored.Filled.ViewList else LinkpointIcons.Nav.TilesGrid,
                    accessibilityLabel = stringResource(R.string.world_places_view_mode_toggle_cd),
                    enabled = !favoritesReorderMode,
                    onClick = onToggleTileView,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("places_view_mode_toggle"),
                )
                if (favorites.size > 1 || favoritesReorderMode) {
                    ThemedButton(
                        onClick = { onFavoritesReorderModeChange(!favoritesReorderMode) },
                        checked = favoritesReorderMode,
                        variant = if (favoritesReorderMode) {
                            ThemedButtonVariant.PRIMARY
                        } else {
                            ThemedButtonVariant.OUTLINED
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("places_favorites_reorder_toggle"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SwapVert,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(
                            text = stringResource(
                                if (favoritesReorderMode) {
                                    R.string.world_places_favorites_done
                                } else {
                                    R.string.world_places_favorites_reorder
                                },
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
        )
    }
    val renderFavoriteRow: @Composable (Int) -> Unit = { idx ->
        val item = favorites[idx]
        val assetId = remember(item, placesSnapshot) {
            placesSnapshot.resolvedTarget(item).assetId ?: item.assetId
        }
        val canMutate = remember(item, placesSnapshot) {
            placesSnapshot.canMutate(item)
        }
        val resolvedDestination = remember(item, placesSnapshot, resolvedLandmarks) {
            PlacesUiLogic.resolveCachedLandmarkDestination(
                item = item,
                placesSnapshot = placesSnapshot,
                resolvedLandmarks = resolvedLandmarks,
            )
        }
        PlacesLandmarkRow(
            item = item,
            isPinned = true,
            canTeleport = isConnected && landmarkTeleportAllowed && assetId != null,
            canTogglePin = isConnected,
            canEdit = isConnected && canMutate && !isMutatingLandmark,
            canDelete = isConnected && canMutate && !isMutatingLandmark,
            canMove = isConnected && canMutate && !isMutatingLandmark && hasDestinationFolders,
            resolvedDestination = resolvedDestination,
            regionHealth = placesLandmarkRegionHealth(item, placesSnapshot, resolvedLandmarks, mapBlocks, mapBlocksFetchedAtMs),
            reorderMode = favoritesReorderMode,
            canMoveUp = idx > 0,
            canMoveDown = idx < favorites.lastIndex,
            onMoveUp = {
                val _ = host.moveFavoriteLandmark(item.id, -1)
            },
            onMoveDown = {
                val _ = host.moveFavoriteLandmark(item.id, +1)
            },
            onTeleport = {
                if (assetId != null) {
                    if (runConnectedSessionAction(
                            host.session,
                            disconnectedMsg,
                            onStatusError,
                        ) {
                            host.session.teleportToLandmark(assetId, item.name)
                        }
                    ) {
                        onDismiss()
                    }
                }
            },
            onTogglePin = {
                val _ = runConnectedSessionAction(
                    host.session,
                    disconnectedMsg,
                    onStatusError,
                ) {
                    host.session.unpinLandmarkFromFavorites(item.id)
                }
            },
            onCopySlurl = { onCopySlurl(item) },
            onShareSlurl = { onShareSlurl(item) },
            onPreviewOnMap = { onPreviewOnMap(item) },
            onEdit = { onEdit(item) },
            onMove = { onMove(item) },
            onDelete = { onDelete(item) },
            onAddToTour = { onAddToTour(item) },
        )
    }
    val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
    if (showTileGrid) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 160.dp),
            modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
                .fillMaxWidth()
                .testTag("places_favorites_grid"),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            item(key = "places_favorites_quick_header", span = { GridItemSpan(maxLineSpan) }) {
                headerContent()
            }
            item(key = "places_favorites_controls", span = { GridItemSpan(maxLineSpan) }) {
                controlsRow()
            }
            if (favorites.isEmpty()) {
                item(key = "places_favorites_empty", span = { GridItemSpan(maxLineSpan) }) {
                    LinkpointStateBlock(
                        message = stringResource(R.string.world_places_empty_favorites),
                        scrollable = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding)
                            .testTag("places_favorites_empty_state"),
                    )
                }
            } else {
                items(favorites.size, key = { idx -> favorites[idx].id }) { idx ->
                    renderFavoriteRow(idx)
                }
            }
        }
    } else {
        LazyColumn(
            modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
                .fillMaxWidth()
                .testTag("places_favorites_list"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            item(key = "places_favorites_quick_header") {
                headerContent()
            }
            item(key = "places_favorites_controls") {
                controlsRow()
            }
            if (favorites.isEmpty()) {
                item(key = "places_favorites_empty") {
                    LinkpointStateBlock(
                        message = stringResource(R.string.world_places_empty_favorites),
                        scrollable = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding)
                            .testTag("places_favorites_empty_state"),
                    )
                }
            } else {
                items(favorites.size, key = { idx -> favorites[idx].id }) { idx ->
                    renderFavoriteRow(idx)
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.PlacesLandmarksTabContent(
    host: ViewerHost,
    placesSnapshot: PlacesInventorySnapshot,
    favorites: List<InventoryItem>,
    resolvedLandmarks: Map<UUID, ResolvedLandmark>,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksFetchedAtMs: Long,
    landmarkTree: LandmarkFolderTree,
    landmarkFilter: String,
    onLandmarkFilterChange: (String) -> Unit,
    filteredLandmarks: List<InventoryItem>,
    flattenedLandmarkRows: List<LandmarkTreeDisplayRow>,
    expandedLandmarkFolderIds: Set<UUID>,
    onExpandedLandmarkFolderIdsChange: (Set<UUID>) -> Unit,
    otherFoldersExpanded: Boolean,
    onOtherFoldersExpandedChange: (Boolean) -> Unit,
    otherFoldersLabel: String,
    tileView: Boolean,
    onToggleTileView: () -> Unit,
    isConnected: Boolean,
    landmarkTeleportAllowed: Boolean,
    isMutatingLandmark: Boolean,
    disconnectedMsg: String,
    onStatusError: (String) -> Unit,
    onRequestNewFolder: () -> Unit,
    onRequestReorderFavorites: () -> Unit,
    onDismiss: () -> Unit,
    onCopySlurl: (InventoryItem) -> Unit,
    onShareSlurl: (InventoryItem) -> Unit,
    onPreviewOnMap: (InventoryItem) -> Unit,
    onEdit: (InventoryItem) -> Unit,
    onMove: (InventoryItem) -> Unit,
    onDelete: (InventoryItem) -> Unit,
    headerContent: @Composable () -> Unit,
    onAddToTour: (InventoryItem) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val isSearchingLandmarks = landmarkFilter.isNotBlank()
    val filterRow: @Composable () -> Unit = {
        AdaptiveContentActionRow(
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            content = {
                ThemedTextField(
                    value = landmarkFilter,
                    onValueChange = onLandmarkFilterChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("places_landmarks_filter"),
                    label = { Text(stringResource(R.string.world_places_filter_landmarks)) },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = {
                        if (landmarkFilter.isNotEmpty()) {
                            ThemedIconButton(
                                onClick = { onLandmarkFilterChange("") },
                                modifier = Modifier
                                    .defaultMinSize(
                                        minWidth = StatePrimitivesDefaults.MIN_CTA_TOUCH_TARGET,
                                        minHeight = StatePrimitivesDefaults.MIN_CTA_TOUCH_TARGET,
                                    )
                                    .testTag("places_landmarks_filter_clear"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.ClearInput,
                                    contentDescription = stringResource(R.string.world_places_clear_landmark_filter_cd),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    },
                    singleLine = true,
                )
            },
            actions = {
                ThemedButton(
                    enabled = isConnected && landmarkTree.rootFolderId != null,
                    variant = ThemedButtonVariant.OUTLINED,
                    onClick = onRequestNewFolder,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("places_new_folder_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(
                        text = stringResource(R.string.world_places_create_folder_button),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedChip(
                    label = stringResource(
                        if (tileView) R.string.world_places_view_mode_list else R.string.world_places_view_mode_tiles,
                    ),
                    icon = if (tileView) Icons.AutoMirrored.Filled.ViewList else LinkpointIcons.Nav.TilesGrid,
                    accessibilityLabel = stringResource(R.string.world_places_view_mode_toggle_cd),
                    onClick = onToggleTileView,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("places_view_mode_toggle"),
                )
            },
        )
    }
    val renderSearchLandmarkRow: @Composable (InventoryItem) -> Unit = { item ->
        val assetId = remember(item, placesSnapshot) {
            placesSnapshot.resolvedTarget(item).assetId ?: item.assetId
        }
        val pinned = remember(item, favorites, placesSnapshot) {
            PlacesUiLogic.isLandmarkPinned(item, favorites, placesSnapshot)
        }
        val canMutate = remember(item, placesSnapshot) {
            placesSnapshot.canMutate(item)
        }
        val resolvedDestination = remember(item, placesSnapshot, resolvedLandmarks) {
            PlacesUiLogic.resolveCachedLandmarkDestination(
                item = item,
                placesSnapshot = placesSnapshot,
                resolvedLandmarks = resolvedLandmarks,
            )
        }
        PlacesLandmarkRow(
            item = item,
            isPinned = pinned,
            canTeleport = isConnected && landmarkTeleportAllowed && assetId != null,
            canTogglePin = isConnected,
            canEdit = isConnected && canMutate && !isMutatingLandmark,
            canDelete = isConnected && canMutate && !isMutatingLandmark,
            canMove = isConnected && canMutate && !isMutatingLandmark && landmarkTree.destinationFolders.isNotEmpty(),
            folderPathLabel = landmarkTree.folderPathByItemId[item.id],
            resolvedDestination = resolvedDestination,
            regionHealth = placesLandmarkRegionHealth(item, placesSnapshot, resolvedLandmarks, mapBlocks, mapBlocksFetchedAtMs),
            onTeleport = {
                if (assetId != null) {
                    if (runConnectedSessionAction(
                            host.session,
                            disconnectedMsg,
                            onStatusError,
                        ) {
                            host.session.teleportToLandmark(assetId, item.name)
                        }
                    ) {
                        onDismiss()
                    }
                }
            },
            onTogglePin = {
                val _ = runConnectedSessionAction(
                    host.session,
                    disconnectedMsg,
                    onStatusError,
                ) {
                    if (pinned) {
                        host.session.unpinLandmarkFromFavorites(item.id)
                    } else {
                        host.session.pinLandmarkToFavorites(item.id)
                    }
                }
            },
            onCopySlurl = { onCopySlurl(item) },
            onShareSlurl = { onShareSlurl(item) },
            onPreviewOnMap = { onPreviewOnMap(item) },
            onEdit = { onEdit(item) },
            onMove = { onMove(item) },
            onDelete = { onDelete(item) },
            onAddToTour = { onAddToTour(item) },
        )
    }
    val renderTreeDisplayRow: @Composable (LandmarkTreeDisplayRow, Boolean) -> Unit = { row, isTileLayout ->
        when (row) {
            is LandmarkTreeDisplayRow.FolderRow -> {
                val node = row.node
                val displayName = if (node.isVirtualOther) otherFoldersLabel else node.name
                PlacesLandmarkFolderRow(
                    name = displayName,
                    landmarkCount = node.totalLandmarkCount,
                    expanded = row.expanded,
                    indentLevel = node.depth,
                    testTag = if (node.folderId != null) {
                        "places_landmark_folder_${node.folderId}"
                    } else {
                        "places_landmark_folder_other"
                    },
                    onToggle = {
                        val folderId = node.folderId
                        if (folderId == null) {
                            onOtherFoldersExpandedChange(!otherFoldersExpanded)
                        } else if (folderId in expandedLandmarkFolderIds) {
                            onExpandedLandmarkFolderIdsChange(expandedLandmarkFolderIds - folderId)
                        } else {
                            onExpandedLandmarkFolderIdsChange(expandedLandmarkFolderIds + folderId)
                            if (!node.isLoaded && isConnected) {
                                val _ = runConnectedSessionAction(
                                    host.session,
                                    disconnectedMsg,
                                    onStatusError,
                                ) {
                                    host.session.loadLandmarkSubfolder(folderId)
                                }
                            }
                        }
                    },
                )
            }

            is LandmarkTreeDisplayRow.LandmarkItemRow -> {
                val item = row.item
                val assetId = remember(item, placesSnapshot) {
                    placesSnapshot.resolvedTarget(item).assetId ?: item.assetId
                }
                val pinned = remember(item, favorites, placesSnapshot) {
                    PlacesUiLogic.isLandmarkPinned(item, favorites, placesSnapshot)
                }
                val canMutate = remember(item, placesSnapshot) {
                    placesSnapshot.canMutate(item)
                }
                val resolvedDestination = remember(item, placesSnapshot, resolvedLandmarks) {
                    PlacesUiLogic.resolveCachedLandmarkDestination(
                        item = item,
                        placesSnapshot = placesSnapshot,
                        resolvedLandmarks = resolvedLandmarks,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = if (isTileLayout) 0.dp else (row.indentLevel * 16).dp),
                ) {
                    PlacesLandmarkRow(
                        item = item,
                        isPinned = pinned,
                        canTeleport = isConnected && landmarkTeleportAllowed && assetId != null,
                        canTogglePin = isConnected,
                        canEdit = isConnected && canMutate && !isMutatingLandmark,
                        canDelete = isConnected && canMutate && !isMutatingLandmark,
                        canMove = isConnected && canMutate && !isMutatingLandmark && landmarkTree.destinationFolders.isNotEmpty(),
                        resolvedDestination = resolvedDestination,
                        regionHealth = placesLandmarkRegionHealth(item, placesSnapshot, resolvedLandmarks, mapBlocks, mapBlocksFetchedAtMs),
                        onTeleport = {
                            if (assetId != null) {
                                if (runConnectedSessionAction(
                                        host.session,
                                        disconnectedMsg,
                                        onStatusError,
                                    ) {
                                        host.session.teleportToLandmark(assetId, item.name)
                                    }
                                ) {
                                    onDismiss()
                                }
                            }
                        },
                        onTogglePin = {
                            val _ = runConnectedSessionAction(
                                host.session,
                                disconnectedMsg,
                                onStatusError,
                            ) {
                                if (pinned) {
                                    host.session.unpinLandmarkFromFavorites(item.id)
                                } else {
                                    host.session.pinLandmarkToFavorites(item.id)
                                }
                            }
                        },
                        onCopySlurl = { onCopySlurl(item) },
                        onShareSlurl = { onShareSlurl(item) },
                        onPreviewOnMap = { onPreviewOnMap(item) },
                        onEdit = { onEdit(item) },
                        onMove = { onMove(item) },
                        onDelete = { onDelete(item) },
                        onAddToTour = { onAddToTour(item) },
                    )
                }
            }
        }
    }
    val favoritesOrderStrip: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing))
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LocalLinkpointDensity.current.compactSpacing)
                    .testTag("places_landmarks_favorites_order_strip"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.world_places_favorites_bar_order),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        items(favorites, key = { "order_chip_${it.id}" }) { fav ->
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = LocalLinkpointLook.current.chipShape,
                                containerColor = cs.surfaceContainerHigh,
                                borderColor = cs.outlineVariant,
                            ) {
                                Text(
                                    text = fav.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                                )
                            }
                        }
                    }
                }
                ThemedButton(
                    onClick = onRequestReorderFavorites,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("places_landmarks_reorder_favorites_button"),
                ) {
                    Text(stringResource(R.string.world_places_favorites_reorder))
                }
            }
        }
    }
    val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
    if (tileView) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 160.dp),
            modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
                .fillMaxWidth()
                .testTag("places_landmarks_grid"),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            item(key = "places_landmarks_quick_header", span = { GridItemSpan(maxLineSpan) }) {
                headerContent()
            }
            item(key = "places_landmarks_filter_row", span = { GridItemSpan(maxLineSpan) }) {
                filterRow()
            }
            if (isSearchingLandmarks) {
                if (filteredLandmarks.isEmpty()) {
                    item(key = "places_landmarks_empty_filter", span = { GridItemSpan(maxLineSpan) }) {
                        LinkpointStateBlock(
                            message = stringResource(R.string.world_places_landmarks_empty_filter),
                            actionLabel = stringResource(R.string.world_places_clear_filter),
                            onAction = { onLandmarkFilterChange("") },
                            scrollable = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding)
                                .testTag("places_landmarks_empty_state"),
                        )
                    }
                } else {
                    gridItems(filteredLandmarks, key = { it.id }) { item ->
                        renderSearchLandmarkRow(item)
                    }
                }
            } else if (landmarkTree.isEmpty) {
                item(key = "places_landmarks_empty", span = { GridItemSpan(maxLineSpan) }) {
                    LinkpointStateBlock(
                        message = stringResource(R.string.world_places_empty_landmarks),
                        scrollable = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding)
                            .testTag("places_landmarks_empty_state"),
                    )
                }
            } else {
                gridItems(
                    items = flattenedLandmarkRows,
                    key = { it.stableKey },
                    span = { row ->
                        if (row is LandmarkTreeDisplayRow.FolderRow) {
                            GridItemSpan(maxLineSpan)
                        } else {
                            GridItemSpan(1)
                        }
                    },
                ) { row ->
                    renderTreeDisplayRow(row, true)
                }
            }
            if (favorites.isNotEmpty()) {
                item(key = "places_landmarks_favorites_order", span = { GridItemSpan(maxLineSpan) }) {
                    favoritesOrderStrip()
                }
            }
        }
    } else {
        LazyColumn(
            modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
                .fillMaxWidth()
                .testTag("places_landmarks_list"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            item(key = "places_landmarks_quick_header") {
                headerContent()
            }
            item(key = "places_landmarks_filter_row") {
                filterRow()
            }
            if (isSearchingLandmarks) {
                if (filteredLandmarks.isEmpty()) {
                    item(key = "places_landmarks_empty_filter") {
                        LinkpointStateBlock(
                            message = stringResource(R.string.world_places_landmarks_empty_filter),
                            actionLabel = stringResource(R.string.world_places_clear_filter),
                            onAction = { onLandmarkFilterChange("") },
                            scrollable = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding)
                                .testTag("places_landmarks_empty_state"),
                        )
                    }
                } else {
                    items(filteredLandmarks, key = { it.id }) { item ->
                        renderSearchLandmarkRow(item)
                    }
                }
            } else if (landmarkTree.isEmpty) {
                item(key = "places_landmarks_empty") {
                    LinkpointStateBlock(
                        message = stringResource(R.string.world_places_empty_landmarks),
                        scrollable = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding)
                            .testTag("places_landmarks_empty_state"),
                    )
                }
            } else {
                items(flattenedLandmarkRows, key = { it.stableKey }) { row ->
                    renderTreeDisplayRow(row, false)
                }
            }
            if (favorites.isNotEmpty()) {
                item(key = "places_landmarks_favorites_order") {
                    favoritesOrderStrip()
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.PlacesHistoryTabContent(
    host: ViewerHost,
    recentLocations: List<TeleportHistoryEntry>,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksFetchedAtMs: Long,
    historySearchQuery: String,
    onHistorySearchQueryChange: (String) -> Unit,
    historySections: List<HistoryDateSection>,
    canLocationTeleport: Boolean,
    canSaveHere: Boolean,
    onDismiss: () -> Unit,
    onCopyHistorySlurl: (TeleportHistoryEntry) -> Unit,
    onSaveHistoryAsLandmark: (TeleportHistoryEntry) -> Unit,
    onShareHistoryQr: (label: String, slurl: String) -> Unit,
    headerContent: @Composable () -> Unit,
    onAddHistoryToTour: (TeleportHistoryEntry) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
    LazyColumn(
        modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
            .fillMaxWidth()
            .testTag("places_history_list"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        item(key = "places_history_quick_header") {
            headerContent()
        }
        item(key = "places_history_search") {
            ThemedTextField(
                value = historySearchQuery,
                onValueChange = onHistorySearchQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("places_history_search"),
                accessibilityLabel = stringResource(R.string.world_teleport_history_search_cd),
                placeholder = {
                    Text(
                        text = stringResource(R.string.shell_teleport_history_dropd_search_region_or_coords),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = {
                    if (historySearchQuery.isNotEmpty()) {
                        ThemedIconButton(
                            onClick = { onHistorySearchQueryChange("") },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("places_history_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(R.string.world_tp_history_clear_search_cd),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                },
                singleLine = true,
            )
        }
        if (recentLocations.isEmpty()) {
            item(key = "places_history_empty") {
                LinkpointStateBlock(
                    message = stringResource(R.string.world_places_empty_history),
                    scrollable = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("places_history_empty_state"),
                )
            }
        } else if (historySections.isEmpty()) {
            item(key = "places_history_empty_filter") {
                LinkpointStateBlock(
                    message = stringResource(R.string.world_places_history_empty_filter),
                    actionLabel = stringResource(R.string.world_places_clear_search),
                    onAction = { onHistorySearchQueryChange("") },
                    scrollable = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("places_history_empty_state"),
                )
            }
        } else {
            historySections.forEach { section ->
                item(key = "history_header_${section.bucket.name}") {
                    val headerLabel = when (section.bucket) {
                        HistoryDateBucket.TODAY -> stringResource(R.string.world_places_history_section_today)
                        HistoryDateBucket.YESTERDAY -> stringResource(R.string.world_places_history_section_yesterday)
                        HistoryDateBucket.EARLIER -> stringResource(R.string.world_places_history_section_earlier)
                    }
                    ThemedSectionTitle(
                        title = headerLabel,
                        fillMaxWidth = true,
                        modifier = Modifier
                            .padding(top = LocalLinkpointDensity.current.microSpacing, bottom = 2.dp, start = LocalLinkpointDensity.current.microSpacing)
                            .testTag("places_history_section_${section.bucket.name.lowercase()}"),
                    )
                }
                items(
                    items = section.entries,
                    key = { "${it.regionName}_${it.x}_${it.y}_${it.z}_${it.timestampMs}" },
                ) { entry ->
                    PlacesHistoryRow(
                        entry = entry,
                        canTeleport = canLocationTeleport,
                        canSaveLandmark = canSaveHere,
                        regionHealth = placesHistoryRegionHealth(entry, mapBlocks, mapBlocksFetchedAtMs),
                        onTeleport = {
                            if (canLocationTeleport) {
                                host.teleportToHistoryLocation(entry)
                                onDismiss()
                            }
                        },
                        onCopySlurl = { onCopyHistorySlurl(entry) },
                        onSaveAsLandmark = { onSaveHistoryAsLandmark(entry) },
                        onPreviewOnMap = {
                            host.previewRegionOnMap(entry.regionName)
                        },
                        onShowQr = {
                            val sx = entry.x.toInt()
                            val sy = entry.y.toInt()
                            val sz = entry.z.toInt()
                            val slurl = PairingPayloadCodec.encodeSlurl(entry.regionName, sx, sy, sz)
                            if (slurl != null) {
                                onShareHistoryQr("${entry.regionName} ($sx, $sy, $sz)", slurl)
                            }
                        },
                        onAddToTour = { onAddHistoryToTour(entry) },
                    )
                }
            }
            item(key = "places_clear_history") {
                val ctx = LocalContext.current
                val snack = LocalSnackbarHostState.current
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    ThemedButton(
                        onClick = {
                            if (snack != null) {
                                clearRecentTeleportHistoryWithUndo(host, ctx, snack)
                            } else {
                                host.clearRecentTeleportLocations()
                            }
                        },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("places_clear_history"),
                    ) {
                        Text(stringResource(R.string.world_places_clear_history))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.PlacesDestinationsTabContent(
    host: ViewerHost,
    activeGrid: Grid,
    destinationsUrl: String,
    destinationsExpanded: Boolean,
    onToggleDestinationsExpanded: () -> Unit,
    destinationsReloadNonce: Int,
    onReloadDestinations: () -> Unit,
    slurlFocusRequester: FocusRequester,
    onDismiss: () -> Unit,
    isCompactHeight: Boolean,
    headerContent: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    if (destinationsUrl.isBlank()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                .testTag("places_destinations_empty_state"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            headerContent()
            Text(
                text = stringResource(R.string.dest_guide_empty_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                modifier = Modifier.linkpointHeading(),
            )
            Text(
                text = stringResource(R.string.dest_guide_empty_body, activeGrid.label),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.dest_guide_open_grid_search),
                        onClick = {
                            onDismiss()
                            host.requestAppNavigation(
                                tab = "MORE",
                                moreScreen = "GRID_SEARCH",
                            )
                        },
                        icon = LinkpointIcons.Action.Search,
                        testTag = "places_destinations_empty_open_search",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.dest_guide_open_teleport),
                        onClick = {
                            val _ = runCatching { slurlFocusRequester.requestFocus() }
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        icon = LinkpointIcons.World.Compass,
                        testTag = "places_destinations_empty_focus_slurl",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            )
        }
    } else {
        val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
        DestinationsGuidePane(
            host = host,
            activeGrid = activeGrid,
            destinationsUrl = destinationsUrl,
            reloadKey = "places-destinations-${activeGrid.key}-$destinationsReloadNonce",
            onReload = onReloadDestinations,
            onSlurlSelected = { dest ->
                host.pendingTeleportPrompt.value = dest
                onDismiss()
            },
            paneTestTag = "places_destinations_pane",
            backButtonTestTag = "places_destinations_back_icon",
            reloadButtonTestTag = "places_destinations_reload_icon",
            webViewTestTag = "places_destinations_webview",
            headerContent = if (!isCompactHeight || unifiedScroll) {
                { headerContent() }
            } else {
                null
            },
            footerContent = {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
                AdaptiveCardActionBar(
                    actions = listOf(
                        AdaptiveCardButtonAction(
                            label = stringResource(
                                if (destinationsExpanded) {
                                    R.string.world_places_destinations_collapse
                                } else {
                                    R.string.world_places_destinations_expand
                                },
                            ),
                            onClick = onToggleDestinationsExpanded,
                            variant = ThemedButtonVariant.OUTLINED,
                            icon = if (destinationsExpanded) {
                                Icons.Filled.CloseFullscreen
                            } else {
                                Icons.Filled.OpenInFull
                            },
                            testTag = "places_destinations_open_fullscreen",
                        ),
                        AdaptiveCardButtonAction(
                            label = stringResource(R.string.world_places_destinations_reload),
                            onClick = onReloadDestinations,
                            variant = ThemedButtonVariant.TEXT,
                            icon = LinkpointIcons.Action.Refresh,
                            weight = null,
                            testTag = "places_destinations_reload",
                        ),
                    ),
                    strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                )
            },
        )
    }
}
