package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.RegionHealthBadge
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun PlacesLandmarkMetadataColumn(
    item: InventoryItem,
    resolvedDestination: ResolvedLandmarkDestination?,
    folderPathLabel: String?,
    titleMaxLines: Int,
    hideDescriptionWhenResolved: Boolean,
    modifier: Modifier = Modifier,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier,
        verticalArrangement = verticalArrangement,
    ) {
        Text(
            text = item.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = cs.onSurface,
            maxLines = titleMaxLines,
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
        }
        val showDescription = item.description.isNotBlank() &&
            (!hideDescriptionWhenResolved || resolvedDestination == null)
        if (showDescription) {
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
}

@Composable
fun PlacesLandmarkPinAndOverflowControls(
    item: InventoryItem,
    isPinned: Boolean,
    canTogglePin: Boolean,
    canEdit: Boolean,
    canDelete: Boolean,
    canMove: Boolean,
    onTogglePin: () -> Unit,
    onShareSlurl: () -> Unit,
    onMove: (() -> Unit)?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onAddToTour: (() -> Unit)? = null,
    leadingMenuItems: (@Composable ColumnScope.(dismissMenu: () -> Unit) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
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
                stringResource(UiComponentsR.string.world_places_unpin_from_favorites)
            } else {
                stringResource(ViewerResourceBridge.stringResByName("world_map_bookmark_pin_to_favorites", "Pin to Favorites"))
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
                contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_places_landmark_actions_cd", "More actions for %1\$s"), item.name),
                tint = cs.onSurfaceVariant,
            )
        }
        ThemedDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            val contentCs = MaterialTheme.colorScheme
            leadingMenuItems?.invoke(this) { menuExpanded = false }
            if (onAddToTour != null) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(ViewerResourceBridge.stringResByName("hop_itinerary_add_to_tour", "Add to Tour"))) },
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
                text = { Text(stringResource(UiComponentsR.string.world_places_action_share_qr)) },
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
                    text = { Text(stringResource(UiComponentsR.string.world_places_action_move_folder)) },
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
                text = { Text(stringResource(ViewerResourceBridge.stringResByName("world_places_action_rename", "Rename"))) },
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
                        text = stringResource(ViewerResourceBridge.stringResByName("world_places_action_delete", "Delete")),
                        color = if (canDelete) contentCs.error else stateTokens.destructiveDisabledContentColor,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Trash,
                        contentDescription = null,
                        tint = if (canDelete) contentCs.error else stateTokens.destructiveDisabledContentColor,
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

@Composable
fun PlacesLandmarkCardHeader(
    item: InventoryItem,
    isPinned: Boolean,
    canTogglePin: Boolean,
    canEdit: Boolean,
    canDelete: Boolean,
    canMove: Boolean,
    folderPathLabel: String?,
    resolvedDestination: ResolvedLandmarkDestination?,
    regionHealth: MapTiles.RegionHealth,
    reorderMode: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onTogglePin: () -> Unit,
    onShareSlurl: () -> Unit,
    onMove: (() -> Unit)?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onAddToTour: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    AdaptiveCompactEntityHeader(
        horizontalSpacing = 10.dp,
        verticalSpacing = 4.dp,
        leading = {
            Icon(
                imageVector = LinkpointIcons.World.LandmarkPin,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(20.dp),
            )
        },
        title = {
            PlacesLandmarkMetadataColumn(
                item = item,
                resolvedDestination = resolvedDestination,
                folderPathLabel = folderPathLabel,
                titleMaxLines = 1,
                hideDescriptionWhenResolved = false,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        trailing = {
            if (MapTiles.showsDestinationBadge(regionHealth)) {
                RegionHealthBadge(
                    health = regionHealth,
                    testTag = "places_landmark_health_${item.id}",
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            }
            if (reorderMode && onMoveUp != null && onMoveDown != null) {
                ThemedIconButton(
                    onClick = onMoveUp,
                    enabled = canMoveUp,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("places_favorite_move_up_${item.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronUp,
                        contentDescription = stringResource(UiComponentsR.string.world_places_favorites_move_up_cd, item.name),
                        tint = if (canMoveUp) cs.primary else rememberThemedControlStateTokens().iconButtonDisabledContentColor,
                    )
                }
                ThemedIconButton(
                    onClick = onMoveDown,
                    enabled = canMoveDown,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("places_favorite_move_down_${item.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronDown,
                        contentDescription = stringResource(UiComponentsR.string.world_places_favorites_move_down_cd, item.name),
                        tint = if (canMoveDown) cs.primary else rememberThemedControlStateTokens().iconButtonDisabledContentColor,
                    )
                }
            } else {
                PlacesLandmarkPinAndOverflowControls(
                    item = item,
                    isPinned = isPinned,
                    canTogglePin = canTogglePin,
                    canEdit = canEdit,
                    canDelete = canDelete,
                    canMove = canMove,
                    onTogglePin = onTogglePin,
                    onShareSlurl = onShareSlurl,
                    onMove = onMove,
                    onEdit = onEdit,
                    onDelete = onDelete,
                    onAddToTour = onAddToTour,
                )
            }
        },
    )
}
