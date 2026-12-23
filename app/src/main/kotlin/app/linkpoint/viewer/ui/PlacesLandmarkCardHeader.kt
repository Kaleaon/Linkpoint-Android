package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.RegionHealthBadge
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedIconButton

@Composable
internal fun PlacesLandmarkCardHeader(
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
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Place,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (resolvedDestination != null) {
                Text(
                    text = resolvedDestination.destination.toDisplayLabel(),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("places_landmark_coords_${item.id}"),
                )
            }
            if (item.description.isNotBlank()) {
                Text(
                    text = item.description,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!folderPathLabel.isNullOrBlank()) {
                Text(
                    text = folderPathLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("places_landmark_path_${item.id}"),
                )
            }
        }
        if (MapTiles.showsDestinationBadge(regionHealth)) {
            Spacer(Modifier.width(6.dp))
            RegionHealthBadge(
                health = regionHealth,
                testTag = "places_landmark_health_${item.id}",
            )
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
                    imageVector = Icons.Filled.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.world_places_favorites_move_up_cd, item.name),
                    tint = if (canMoveUp) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.38f),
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
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.world_places_favorites_move_down_cd, item.name),
                    tint = if (canMoveDown) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.38f),
                )
            }
        } else {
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
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.world_places_landmark_actions_cd, item.name),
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
                            modifier = Modifier.testTag("places_landmark_action_add_tour_${item.id}"),
                        )
                    }
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.world_places_action_share_qr)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.QrCode2,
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
                                    imageVector = Icons.AutoMirrored.Filled.DriveFileMove,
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
                                imageVector = Icons.Filled.Edit,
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
                    ThemedDropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.world_places_action_delete),
                                color = if (canDelete) cs.error else cs.onSurface.copy(alpha = 0.38f),
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = null,
                                tint = if (canDelete) cs.error else cs.onSurface.copy(alpha = 0.38f),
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
