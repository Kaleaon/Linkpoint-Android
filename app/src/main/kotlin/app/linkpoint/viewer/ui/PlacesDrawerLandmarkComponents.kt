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
internal fun EditLandmarkDialog(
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
        title = stringResource(R.string.world_places_edit_landmark_title),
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
                Text(stringResource(R.string.world_map_bookmark_save))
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
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        ThemedTextField(
            value = nameInput,
            onValueChange = { nameInput = it.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH) },
            label = { Text(stringResource(R.string.world_map_bookmark_name_label)) },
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
            label = { Text(stringResource(R.string.world_places_landmark_description_label)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .then(descriptionInputModifier)
                .testTag("landmark_edit_description_input"),
        )
    }
}

internal fun placesLandmarkRegionHealth(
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

internal fun placesHistoryRegionHealth(
    entry: TeleportHistoryEntry,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksFetchedAtMs: Long,
): MapTiles.RegionHealth {
    if (entry.regionHandle == 0L) return MapTiles.RegionHealth.UNKNOWN
    return MapTiles.regionHealth(mapBlocks[entry.gridX to entry.gridY], mapBlocksFetchedAtMs, System.currentTimeMillis())
}

@Composable
internal fun LandmarkDestinationFolderPicker(
    label: String,
    selectedPath: String,
    folders: List<LandmarkDestinationFolder>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelect: (LandmarkDestinationFolder) -> Unit,
    selectorTag: String,
    optionTagPrefix: String,
) {
    val cs = MaterialTheme.colorScheme
    Box(modifier = Modifier.fillMaxWidth()) {
        ThemedClickableSurface(
            onClick = { onExpandedChange(true) },
            shape = LocalLinkpointLook.current.tileShape,
            color = cs.surfaceContainerLow,
            border = LocalLinkpointLook.current.borderStroke(cs.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .linkpointExpandableSemantics(
                    expanded = expanded,
                    role = Role.DropdownList,
                )
                .testTag(selectorTag),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.Folder,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = selectedPath,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        ThemedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            for (folder in folders) {
                ThemedDropdownMenuItem(
                    text = {
                        Text(
                            text = if (folder.depth > 0) {
                                "${"  ".repeat(folder.depth)}${folder.name}"
                            } else {
                                folder.name
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Inventory.Folder,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = { onSelect(folder) },
                    modifier = Modifier.testTag("$optionTagPrefix${folder.folderId}"),
                )
            }
        }
    }
}

@Composable
internal fun PlacesLandmarkFolderRow(
    name: String,
    landmarkCount: Int,
    expanded: Boolean,
    indentLevel: Int,
    testTag: String,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val toggleLabel = stringResource(
        if (expanded) R.string.world_places_folder_collapse_cd else R.string.world_places_folder_expand_cd,
        name,
    )
    ThemedClickableSurface(
        onClick = onToggle,
        shape = LocalLinkpointLook.current.tileShape,
        color = cs.surfaceContainer,
        border = LocalLinkpointLook.current.borderStroke(cs.outlineVariant),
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
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Icon(
                imageVector = LinkpointIcons.Inventory.Folder,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "$name ($landmarkCount)",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
internal fun PlacesPanelHeaderActions(
    currentRegion: RegionInfo?,
    canSaveHere: Boolean,
    isConnected: Boolean,
    showCollapseToggle: Boolean,
    collapsed: Boolean,
    onCreateLandmarkHere: () -> Unit,
    onShareCurrentQr: (String) -> Unit,
    onToggleCollapsed: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val regionName = currentRegion?.name?.takeIf { it.isNotBlank() }
    if (regionName != null) {
        ThemedIconButton(
            enabled = canSaveHere,
            onClick = onCreateLandmarkHere,
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("places_create_landmark_here"),
        ) {
            Icon(Icons.Filled.AddLocationAlt, stringResource(R.string.world_places_create_landmark_cd), tint = if (isConnected) cs.primary else cs.onSurfaceVariant)
        }
        ThemedIconButton(
            onClick = { onShareCurrentQr(regionName) },
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("places_share_current_qr"),
        ) {
            Icon(LinkpointIcons.Action.QrCode, stringResource(R.string.qr_places_share_current_cd), tint = cs.primary)
        }
    }
    if (showCollapseToggle) {
        ThemedToolPanelCollapseButton(collapsed = collapsed, onToggle = onToggleCollapsed, testTag = "places_collapse_toggle")
    }
}

@Composable
internal fun PlacesLandmarkRow(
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
    reorderMode: Boolean = false,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    regionHealth: MapTiles.RegionHealth = MapTiles.RegionHealth.UNKNOWN,
    resolvedDestination: ResolvedLandmarkDestination? = null,
    onAddToTour: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("places_landmark_row_${item.id}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing, top = LocalLinkpointDensity.current.menuItemVerticalPadding, bottom = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            PlacesLandmarkCardHeader(
                item = item,
                isPinned = isPinned,
                canTogglePin = canTogglePin,
                canEdit = canEdit,
                canDelete = canDelete,
                canMove = canMove,
                folderPathLabel = folderPathLabel,
                resolvedDestination = resolvedDestination,
                regionHealth = regionHealth,
                reorderMode = reorderMode,
                canMoveUp = canMoveUp,
                canMoveDown = canMoveDown,
                onMoveUp = onMoveUp,
                onMoveDown = onMoveDown,
                onTogglePin = onTogglePin,
                onShareSlurl = onShareSlurl,
                onMove = onMove,
                onEdit = onEdit,
                onDelete = onDelete,
                onAddToTour = onAddToTour,
            )
            if (!reorderMode) {
                PlacesLandmarkActionFooter(
                    itemId = item.id,
                    canTeleport = canTeleport,
                    onTeleport = onTeleport,
                    onPreviewOnMap = onPreviewOnMap,
                    onCopySlurl = onCopySlurl,
                )
            }
        }
    }
}

@Composable
private fun PlacesLandmarkActionFooter(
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
                text = stringResource(R.string.world_map_landmarks_teleport),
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
                text = stringResource(R.string.world_places_action_show_on_map),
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
                text = stringResource(R.string.world_places_action_copy_slurl),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
