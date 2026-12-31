package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.PlacesInventorySnapshot
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.ResponsiveLazyTileGrid
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun ColumnScope.PlacesFavoritesTabContent(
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
                    title = stringResource(FeatureInventoryR.string.world_places_favorites_bar_toggle),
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
                        if (showTileGrid) ViewerResourceBridge.stringResByName("world_places_view_mode_list", "List") else ViewerResourceBridge.stringResByName("world_places_view_mode_tiles", "Tiles"),
                    ),
                    icon = if (showTileGrid) LinkpointIcons.Layout.ViewList else LinkpointIcons.Nav.TilesGrid,
                    accessibilityLabel = stringResource(ViewerResourceBridge.stringResByName("world_places_view_mode_toggle_cd", "Toggle places tile or list view")),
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
                            imageVector = LinkpointIcons.Action.SwapVertical,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(
                            text = stringResource(
                                if (favoritesReorderMode) {
                                    FeatureInventoryR.string.world_places_favorites_done
                                } else {
                                    ViewerResourceBridge.stringResByName("world_places_favorites_reorder", "Reorder")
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
        val onTeleport: () -> Unit = {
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
        }
        val onTogglePin: () -> Unit = {
            val _ = runConnectedSessionAction(
                host.session,
                disconnectedMsg,
                onStatusError,
            ) {
                host.session.unpinLandmarkFromFavorites(item.id)
            }
        }
        val regionHealth = placesLandmarkRegionHealth(item, placesSnapshot, resolvedLandmarks, mapBlocks, mapBlocksFetchedAtMs)
        if (showTileGrid) {
            PlacesLandmarkTileCard(
                item = item,
                isPinned = true,
                canTeleport = isConnected && landmarkTeleportAllowed && assetId != null,
                canTogglePin = isConnected,
                canEdit = isConnected && canMutate && !isMutatingLandmark,
                canDelete = isConnected && canMutate && !isMutatingLandmark,
                canMove = isConnected && canMutate && !isMutatingLandmark && hasDestinationFolders,
                resolvedDestination = resolvedDestination,
                regionHealth = regionHealth,
                onTeleport = onTeleport,
                onTogglePin = onTogglePin,
                onCopySlurl = { onCopySlurl(item) },
                onShareSlurl = { onShareSlurl(item) },
                onPreviewOnMap = { onPreviewOnMap(item) },
                onEdit = { onEdit(item) },
                onMove = { onMove(item) },
                onDelete = { onDelete(item) },
                onAddToTour = { onAddToTour(item) },
            )
        } else {
            PlacesLandmarkRow(
                item = item,
                isPinned = true,
                canTeleport = isConnected && landmarkTeleportAllowed && assetId != null,
                canTogglePin = isConnected,
                canEdit = isConnected && canMutate && !isMutatingLandmark,
                canDelete = isConnected && canMutate && !isMutatingLandmark,
                canMove = isConnected && canMutate && !isMutatingLandmark && hasDestinationFolders,
                resolvedDestination = resolvedDestination,
                regionHealth = regionHealth,
                reorderMode = favoritesReorderMode,
                canMoveUp = idx > 0,
                canMoveDown = idx < favorites.lastIndex,
                onMoveUp = {
                    val _ = host.moveFavoriteLandmark(item.id, -1)
                },
                onMoveDown = {
                    val _ = host.moveFavoriteLandmark(item.id, +1)
                },
                onTeleport = onTeleport,
                onTogglePin = onTogglePin,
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
    val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
    if (showTileGrid) {
        ResponsiveLazyTileGrid(
            minColumnWidth = 196.dp,
            maxColumns = 3,
            modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
                .fillMaxWidth(),
            gridModifier = Modifier.testTag("places_favorites_grid"),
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
                        message = stringResource(ViewerResourceBridge.stringResByName("world_places_empty_favorites", "No favorites pinned yet. Pin a landmark from the Landmarks tab or bookmark your current location.")),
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
        val look = LocalLinkpointLook.current
        val headerExtraBottomSpace = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
        LazyColumn(
            modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
                .fillMaxWidth()
                .testTag("places_favorites_list"),
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
        ) {
            item(key = "places_favorites_quick_header") {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = headerExtraBottomSpace)) {
                    headerContent()
                }
            }
            item(key = "places_favorites_controls") {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = headerExtraBottomSpace)) {
                    controlsRow()
                }
            }
            if (favorites.isEmpty()) {
                item(key = "places_favorites_empty") {
                    LinkpointStateBlock(
                        message = stringResource(ViewerResourceBridge.stringResByName("world_places_empty_favorites", "No favorites pinned yet. Pin a landmark from the Landmarks tab or bookmark your current location.")),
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
