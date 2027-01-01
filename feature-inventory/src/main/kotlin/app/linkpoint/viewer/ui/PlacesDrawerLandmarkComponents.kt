package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.PlacesInventorySnapshot
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.linkpointExpandableSemantics
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun EditLandmarkDialog(
    initialName: String,
    initialDescription: String,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String, description: String) -> Unit,
    modifier: Modifier = Modifier,
    nameInputModifier: Modifier = Modifier,
    descriptionInputModifier: Modifier = Modifier,
) {
    var nameInput by rememberSaveable(initialName) {
        mutableStateOf(initialName.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH))
    }
    var descriptionInput by rememberSaveable(initialDescription) {
        mutableStateOf(initialDescription.take(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH))
    }
    val canSave = enabled && PlacesUiLogic.sanitizeLandmarkName(nameInput).isNotEmpty()

    ThemedDialog(
        title = stringResource(FeatureInventoryR.string.world_places_edit_landmark_title),
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("landmark_edit_dialog"),
        confirmButton = {
            ThemedButton(
                enabled = canSave,
                onClick = {
                    onSave(
                        PlacesUiLogic.sanitizeLandmarkName(nameInput),
                        PlacesUiLogic.sanitizeLandmarkDescription(descriptionInput),
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("landmark_edit_save_button"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_map_bookmark_save", "Save")))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("landmark_edit_cancel_button"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        ThemedTextField(
            value = nameInput,
            onValueChange = { nameInput = it.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH) },
            label = { Text(stringResource(ViewerResourceBridge.stringResByName("world_map_bookmark_name_label", "Landmark name"))) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .then(nameInputModifier)
                .testTag("landmark_edit_name_input"),
        )
        Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
        ThemedTextField(
            value = descriptionInput,
            onValueChange = { descriptionInput = it.take(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH) },
            label = { Text(stringResource(FeatureInventoryR.string.world_places_landmark_description_label)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .then(descriptionInputModifier)
                .testTag("landmark_edit_description_input"),
        )
    }
}

fun placesLandmarkRegionHealth(
    item: InventoryItem,
    placesSnapshot: PlacesInventorySnapshot,
    resolvedLandmarks: Map<java.util.UUID, ResolvedLandmark>,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksFetchedAtMs: Long,
): MapTiles.RegionHealth {
    val target = placesSnapshot.resolvedTarget(item)
    val resolved = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id]
    val gx = resolved?.gridX ?: return MapTiles.RegionHealth.UNKNOWN
    val gy = resolved.gridY ?: return MapTiles.RegionHealth.UNKNOWN
    return MapTiles.regionHealth(mapBlocks[gx to gy], mapBlocksFetchedAtMs, System.currentTimeMillis())
}

fun placesHistoryRegionHealth(
    entry: TeleportHistoryEntry,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksFetchedAtMs: Long,
): MapTiles.RegionHealth {
    if (entry.regionHandle == 0L) return MapTiles.RegionHealth.UNKNOWN
    return MapTiles.regionHealth(mapBlocks[entry.gridX to entry.gridY], mapBlocksFetchedAtMs, System.currentTimeMillis())
}

@Composable
fun PlacesLandmarkFolderRow(
    name: String,
    landmarkCount: Int,
    expanded: Boolean,
    indentLevel: Int,
    testTag: String,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val toggleLabel = stringResource(
        if (expanded) FeatureInventoryR.string.world_places_folder_collapse_cd else FeatureInventoryR.string.world_places_folder_expand_cd,
        name,
    )
    ThemedClickableSurface(
        onClick = onToggle,
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.tileShape,
        color = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (indentLevel * 16).dp)
            .defaultMinSize(minHeight = 48.dp)
            .linkpointExpandableSemantics(
                expanded = expanded,
                role = Role.Button,
                onClickLabel = toggleLabel,
            )
            .testTag(testTag),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = if (expanded) LinkpointIcons.Nav.ExpandMore else LinkpointIcons.Nav.ChevronRight,
                contentDescription = null,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Icon(
                imageVector = LinkpointIcons.Inventory.Folder,
                contentDescription = null,
                tint = contentCs.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "$name ($landmarkCount)",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun PlacesPanelHeaderActions(
    currentRegion: RegionInfo?,
    canSaveHere: Boolean,
    isConnected: Boolean,
    showCollapseToggle: Boolean,
    collapsed: Boolean,
    onCreateLandmarkHere: () -> Unit,
    onShareCurrentQr: (String) -> Unit,
    onToggleCollapsed: () -> Unit,
    hideLocation: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val regionName = currentRegion?.name?.takeIf { it.isNotBlank() }
    if (regionName != null && PlacesUiLogic.canShareCurrentLocationQr(regionName, hideLocation)) {
        ThemedIconButton(
            enabled = canSaveHere && !hideLocation,
            onClick = onCreateLandmarkHere,
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("places_create_landmark_here"),
        ) {
            Icon(LinkpointIcons.World.AddLocation, stringResource(FeatureInventoryR.string.world_places_create_landmark_cd), tint = if (isConnected) cs.primary else cs.onSurfaceVariant)
        }
        ThemedIconButton(
            onClick = { onShareCurrentQr(regionName) },
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("places_share_current_qr"),
        ) {
            Icon(LinkpointIcons.Action.QrCode, stringResource(FeatureInventoryR.string.qr_places_share_current_cd), tint = cs.primary)
        }
    }
    if (showCollapseToggle) {
        ThemedToolPanelCollapseButton(collapsed = collapsed, onToggle = onToggleCollapsed, testTag = "places_collapse_toggle")
    }
}

@Composable
fun PlacesLandmarkActionFooter(
    itemId: UUID,
    canTeleport: Boolean,
    onTeleport: () -> Unit,
    onPreviewOnMap: () -> Unit,
    onCopySlurl: () -> Unit,
) {
    ThemedFlowActionRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = LocalLinkpointDensity.current.textButtonHorizontalPadding),
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        ThemedButton(
            enabled = canTeleport,
            variant = ThemedButtonVariant.PRIMARY,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 0.dp),
            onClick = onTeleport,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("places_landmark_action_teleport_$itemId"),
        ) {
            Icon(
                imageVector = LinkpointIcons.World.Compass,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("world_map_landmarks_teleport", "Teleport")),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            variant = ThemedButtonVariant.OUTLINED,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 0.dp),
            onClick = onPreviewOnMap,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("places_landmark_action_map_$itemId"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.WorldMap,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("world_places_action_show_on_map", "Show on Map")),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            variant = ThemedButtonVariant.OUTLINED,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 0.dp),
            onClick = onCopySlurl,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("places_landmark_action_copy_slurl_$itemId"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Copy,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("world_places_action_copy_slurl", "Copy SLurl")),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
