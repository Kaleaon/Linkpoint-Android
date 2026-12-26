package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.QrCode2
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedIconButton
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
): Dp = if (isTileViewActive && windowWidthDp >= 600.dp) 720.dp else 420.dp

internal fun resolvePlacesPanelWidthPolicy(
    windowWidthDp: Dp,
    isFullWidth: Boolean,
    isTileViewActive: Boolean,
): PanelContentWidthPolicy = when {
    isFullWidth -> PanelContentWidthPolicy.FULL_WORKSPACE
    isTileViewActive && windowWidthDp >= 600.dp -> PanelContentWidthPolicy.WIDE_GRID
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
    val windowWidthDp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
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
    val isWideTileViewActive = isEffectiveTileViewActive && windowWidthDp >= 600.dp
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
                        imageVector = Icons.Filled.AddLocationAlt,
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
                                    imageVector = Icons.Filled.AddLocationAlt,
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
                                    imageVector = Icons.Filled.QrCode2,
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
