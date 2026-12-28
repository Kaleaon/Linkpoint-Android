package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.placesLayoutMode
import app.linkpoint.viewer.data.placesLayoutModeOverride
import app.linkpoint.viewer.layout.LpLayoutPackDescriptors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.RegionHealthBadge
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens

internal fun resolvePlacesTileView(
    prefOverride: String?,
    defaultTileView: Boolean,
): Boolean = when {
    prefOverride.equals(InventoryLayoutMode.GRID.prefValue, ignoreCase = true) -> true
    prefOverride.equals(InventoryLayoutMode.LIST.prefValue, ignoreCase = true) -> false
    else -> defaultTileView
}

internal fun resolvePlacesDrawerMaxWidth(
    windowWidthDp: Dp,
    isTileViewActive: Boolean,
): Dp = if (isTileViewActive && windowWidthDp >= MEDIUM_WIDTH_BREAKPOINT) 720.dp else 420.dp

internal fun resolvePlacesPanelWidthPolicy(
    windowWidthDp: Dp,
    isFullWidth: Boolean,
    isTileViewActive: Boolean,
): PanelContentWidthPolicy = when {
    isFullWidth -> PanelContentWidthPolicy.FULL_WORKSPACE
    isTileViewActive && windowWidthDp >= MEDIUM_WIDTH_BREAKPOINT -> PanelContentWidthPolicy.WIDE_GRID
    else -> PanelContentWidthPolicy.READING
}

internal data class PlacesTileViewState(
    val tileView: Boolean,
    val onToggleTileView: () -> Unit,
    val drawerMaxWidth: Dp,
    val isWideTileViewActive: Boolean = false,
)

@Composable
internal fun rememberPlacesTileViewState(
    host: ViewerHost,
    effectiveTab: PlacesTab,
    favoritesReorderMode: Boolean,
): PlacesTileViewState {
    val windowClass = currentLinkpointWindowClass()
    val windowWidthDp = windowClass.widthDp.dp
    val activePackKey = LocalLinkpointLayout.current.key
    val defaultPlacesTileView = remember(activePackKey) {
        LpLayoutPackDescriptors.isTileNavPack(activePackKey)
    }
    var placesTileView by remember(host) {
        mutableStateOf(
            resolvePlacesTileView(
                prefOverride = host.prefs.placesLayoutModeOverride,
                defaultTileView = defaultPlacesTileView,
            ),
        )
    }
    LaunchedEffect(host, defaultPlacesTileView) {
        if (host.prefs.placesLayoutModeOverride == null) {
            placesTileView = defaultPlacesTileView
        }
    }
    val onTogglePlacesTileView: () -> Unit = {
        val next = !placesTileView
        placesTileView = next
        host.prefs.placesLayoutMode = if (next) {
            InventoryLayoutMode.GRID.prefValue
        } else {
            InventoryLayoutMode.LIST.prefValue
        }
    }
    val isEffectiveTileViewActive = when (effectiveTab) {
        PlacesTab.FAVORITES -> placesTileView && !favoritesReorderMode
        PlacesTab.LANDMARKS -> placesTileView
        PlacesTab.HISTORY, PlacesTab.DESTINATIONS, PlacesTab.ITINERARIES -> false
    }
    val isWideTileViewActive = isEffectiveTileViewActive && !windowClass.isCompactPhone
    val drawerMaxWidth = resolvePlacesDrawerMaxWidth(
        windowWidthDp = windowWidthDp,
        isTileViewActive = isEffectiveTileViewActive,
    )
    return PlacesTileViewState(
        tileView = placesTileView,
        onToggleTileView = onTogglePlacesTileView,
        drawerMaxWidth = drawerMaxWidth,
        isWideTileViewActive = isWideTileViewActive,
    )
}

private val PLACES_TILE_TELEPORT_LABEL_MIN_WIDTH = 72.dp

@Composable
internal fun PlacesLandmarkTileCard(
    item: InventoryItem,
    isPinned: Boolean,
    canTeleport: Boolean,
    canTogglePin: Boolean,
    canEdit: Boolean,
    canDelete: Boolean,
    onTeleport: () -> Unit,
    onTogglePin: () -> Unit,
    onCopySlurl: () -> Unit,
    onShareSlurl: () -> Unit,
    onPreviewOnMap: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    canMove: Boolean = false,
    onMove: (() -> Unit)? = null,
    folderPathLabel: String? = null,
    regionHealth: MapTiles.RegionHealth = MapTiles.RegionHealth.UNKNOWN,
    resolvedDestination: ResolvedLandmarkDestination? = null,
    onAddToTour: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    var menuExpanded by remember { mutableStateOf(false) }

    ThemedSurface(
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("places_landmark_row_${item.id}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = density.listSpacing,
                    end = density.microSpacing,
                    top = density.menuItemVerticalPadding,
                    bottom = density.microSpacing,
                ),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = density.microSpacing),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.World.LandmarkPin,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing / 2),
                ) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = cs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("places_landmark_title_${item.id}"),
                    )
                    if (resolvedDestination != null) {
                        Text(
                            text = resolvedDestination.destination.toDisplayLabel(),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("places_landmark_coords_${item.id}"),
                        )
                    } else if (item.description.isNotBlank()) {
                        Text(
                            text = item.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (!folderPathLabel.isNullOrBlank()) {
                        Text(
                            text = folderPathLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("places_landmark_path_${item.id}"),
                        )
                    }
                }
                if (MapTiles.showsDestinationBadge(regionHealth)) {
                    RegionHealthBadge(
                        health = regionHealth,
                        testTag = "places_landmark_health_${item.id}",
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BoxWithConstraints(
                    modifier = Modifier.weight(1f),
                ) {
                    val showTeleportLabel = maxWidth >= PLACES_TILE_TELEPORT_LABEL_MIN_WIDTH
                    val teleportLabel = stringResource(R.string.world_map_landmarks_teleport)
                    ThemedButton(
                        enabled = canTeleport,
                        variant = ThemedButtonVariant.PRIMARY,
                        contentPadding = PaddingValues(horizontal = density.compactSpacing, vertical = 0.dp),
                        onClick = onTeleport,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("places_landmark_action_teleport_${item.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.World.Compass,
                            contentDescription = if (showTeleportLabel) null else teleportLabel,
                            modifier = Modifier.size(16.dp),
                        )
                        if (showTeleportLabel) {
                            Spacer(Modifier.width(density.microSpacing))
                            Text(
                                text = teleportLabel,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                ThemedIconButton(
                    onClick = onTogglePin,
                    enabled = canTogglePin,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("places_pin_toggle_${item.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Favorite,
                        contentDescription = if (isPinned) {
                            stringResource(R.string.world_places_unpin_from_favorites)
                        } else {
                            stringResource(R.string.world_map_bookmark_pin_to_favorites)
                        },
                        tint = if (isPinned) cs.primary else cs.onSurfaceVariant,
                    )
                }
                Box {
                    ThemedIconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("places_landmark_more_${item.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.MoreVertical,
                            contentDescription = stringResource(R.string.world_places_landmark_actions_cd, item.name),
                            tint = cs.onSurfaceVariant,
                        )
                    }
                    ThemedDropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.world_places_action_show_on_map)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Nav.WorldMap,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onPreviewOnMap()
                            },
                            modifier = Modifier.testTag("places_landmark_action_map_${item.id}"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.world_places_action_copy_slurl)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Copy,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onCopySlurl()
                            },
                            modifier = Modifier.testTag("places_landmark_action_copy_slurl_${item.id}"),
                        )
                        if (onAddToTour != null) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.hop_itinerary_add_to_tour)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onAddToTour()
                                },
                                modifier = Modifier.testTag("places_landmark_action_add_tour_${item.id}"),
                            )
                        }
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.world_places_action_share_qr)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onShareSlurl()
                            },
                            modifier = Modifier.testTag("places_landmark_action_share_${item.id}"),
                        )
                        if (onMove != null) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.world_places_action_move_folder)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.Inventory.FolderImport,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                enabled = canMove,
                                onClick = {
                                    menuExpanded = false
                                    onMove()
                                },
                                modifier = Modifier.testTag("places_landmark_action_move_${item.id}"),
                            )
                        }
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.world_places_action_rename)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            enabled = canEdit,
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            },
                            modifier = Modifier.testTag("places_landmark_action_edit_${item.id}"),
                        )
                        val stateTokens = rememberThemedControlStateTokens()
                        ThemedDropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.world_places_action_delete),
                                    color = if (canDelete) cs.error else stateTokens.destructiveDisabledContentColor,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Trash,
                                    contentDescription = null,
                                    tint = if (canDelete) cs.error else stateTokens.destructiveDisabledContentColor,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            enabled = canDelete,
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                            modifier = Modifier.testTag("places_landmark_action_delete_${item.id}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlacesHistoryRow(
    entry: TeleportHistoryEntry,
    canTeleport: Boolean,
    onTeleport: () -> Unit,
    onPreviewOnMap: () -> Unit,
    onShowQr: () -> Unit,
    canSaveLandmark: Boolean = false,
    onCopySlurl: () -> Unit = {},
    onSaveAsLandmark: () -> Unit = {},
    regionHealth: MapTiles.RegionHealth = MapTiles.RegionHealth.UNKNOWN,
    onAddToTour: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
    val rowKey = "${entry.regionName}_${entry.timestampMs}"
    ThemedClickableSurface(
        onClick = onTeleport,
        enabled = canTeleport,
        shape = LocalLinkpointLook.current.tileShape,
        color = cs.surfaceContainerLow,
        border = LocalLinkpointLook.current.borderStroke(cs.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .testTag("places_history_row_$rowKey"),
    ) {
        AdaptiveContentActionRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = LocalLinkpointDensity.current.screenPadding, end = 4.dp, top = 6.dp, bottom = 6.dp),
            content = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.History,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.regionName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${entry.x.toInt()}, ${entry.y.toInt()}, ${entry.z.toInt()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (MapTiles.showsDestinationBadge(regionHealth)) {
                        Spacer(Modifier.width(6.dp))
                        RegionHealthBadge(
                            health = regionHealth,
                            testTag = "places_history_health_${entry.regionName}_${entry.timestampMs}",
                        )
                    }
                }
            },
            actions = {
                ThemedIconButton(
                    onClick = onCopySlurl,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("places_history_copy_slurl_$rowKey"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Copy,
                        contentDescription = stringResource(R.string.world_places_history_copy_slurl_cd, entry.regionName),
                        tint = cs.primary,
                    )
                }
                ThemedIconButton(
                    onClick = onSaveAsLandmark,
                    enabled = canSaveLandmark,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("places_history_save_landmark_$rowKey"),
                ) {
                    val stateTokens = rememberThemedControlStateTokens()
                    Icon(
                        imageVector = LinkpointIcons.World.AddLocation,
                        contentDescription = stringResource(R.string.world_places_history_save_landmark_cd, entry.regionName),
                        tint = if (canSaveLandmark) cs.primary else stateTokens.iconButtonDisabledContentColor,
                    )
                }
                Box {
                    ThemedIconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("places_history_more_$rowKey"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.MoreVertical,
                            contentDescription = stringResource(R.string.world_places_landmark_actions_cd, entry.regionName),
                            tint = cs.onSurfaceVariant,
                        )
                    }
                    ThemedDropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        if (onAddToTour != null) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.hop_itinerary_add_to_tour)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onAddToTour()
                                },
                                modifier = Modifier.testTag("places_history_action_add_tour_$rowKey"),
                            )
                        }
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.world_places_action_copy_slurl)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Copy,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onCopySlurl()
                            },
                            modifier = Modifier.testTag("places_history_action_copy_slurl_$rowKey"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.world_places_history_save_landmark)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.World.AddLocation,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            enabled = canSaveLandmark,
                            onClick = {
                                menuExpanded = false
                                onSaveAsLandmark()
                            },
                            modifier = Modifier.testTag("places_history_action_save_landmark_$rowKey"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.world_places_action_show_on_map)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Nav.WorldMap,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onPreviewOnMap()
                            },
                            modifier = Modifier.testTag("places_history_action_map_$rowKey"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.world_places_action_share_qr)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.QrCode,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onShowQr()
                            },
                            modifier = Modifier.testTag("places_history_qr_$rowKey"),
                        )
                    }
                }
            },
        )
    }
}
