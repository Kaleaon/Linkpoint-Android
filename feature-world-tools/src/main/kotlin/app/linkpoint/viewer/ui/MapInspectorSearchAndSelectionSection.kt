package app.linkpoint.viewer.ui

import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.LocalCoordinates
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveCoordinateInputGroup
import app.linkpoint.viewer.ui.components.RegionHealthBadge
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun MapInspectorSearchAndSelectionSection(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    isConnected: Boolean,
    disconnectedMsg: String,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    selectSearchResult: (MapBlockInfo, SlurlDestination?) -> Unit,
    onDestinationChange: (String) -> Unit,
    sel: MapTapResult.OnlineRegion?,
    selIsSameRegion: Boolean,
    defaultSelectedZ: Float,
    resolvedX: Float,
    resolvedY: Float,
    resolvedZ: Float,
    showInlineSearchResults: Boolean = true,
    parsedLocalCoordinates: LocalCoordinates? = null,
    coordinateJumpRegionName: String? = null,
    isSelectedRegionTarget: Boolean = false,
    onJumpToCoordinates: (LocalCoordinates) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    with(uiState) {
        // Live Region Search Results (Find)
        if (!showInlineSearchResults) {
            // Compact portrait renders live search results in WorldMapFloatingSearchResultsOverlay.
        } else if (parsedLocalCoordinates != null || searchResults.isNotEmpty()) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = LocalLinkpointLook.current.tileShape,
                containerColor = cs.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("map_search_results_list"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .adaptiveViewportMaxHeight(
                            viewportFraction = 0.32f,
                            fallbackMaxHeight = 196.dp,
                        )
                        .compactChromeAdaptiveVerticalScroll()
                        .selectableGroup(),
                ) {
                    if (parsedLocalCoordinates != null) {
                        MapCoordinateJumpSuggestionRow(
                            coordinates = parsedLocalCoordinates,
                            regionName = coordinateJumpRegionName,
                            isSelectedRegion = isSelectedRegionTarget,
                            showDivider = searchResults.isNotEmpty(),
                            onClick = { onJumpToCoordinates(parsedLocalCoordinates) },
                        )
                    }
                    searchResults.forEachIndexed { idx, block ->
                        val isSelected = sel != null && sel.gridX == block.x && sel.gridY == block.y
                        MapSearchResultRow(
                            block = block,
                            isSelected = isSelected,
                            minHeight = 52.dp,
                            trailingSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                            showDivider = idx < searchResults.lastIndex,
                            onClick = { selectSearchResult(block, null) },
                        )
                    }
                }
            }
        } else if (isSearching) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("map_search_loading"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                SkeletonCardList(
                    count = 2,
                    contentDescription = stringResource(UiComponentsR.string.world_map_searching_regions),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(UiComponentsR.string.world_map_searching_regions),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        } else if (searchError != null) {
            ThemedInlineStatusBanner(
                message = searchError!!,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("map_search_error"),
            )
        } else if (lastSearchQuery != null) {
            Text(
                text = stringResource(UiComponentsR.string.world_map_no_regions_found, lastSearchQuery!!),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("map_search_no_results"),
            )
        }

        // Editable X / Y / Z Coordinate Overrides + Selected Region Teleport CTA
        if (sel != null) {
            val updateDestinationFromOverrides: (String, String, String) -> Unit = { rawX, rawY, rawZ ->
                val nx = MapScreenAccessibility.parseCoordinateOverride(rawX, sel.localX, isZ = false)
                val ny = MapScreenAccessibility.parseCoordinateOverride(rawY, sel.localY, isZ = false)
                val nz = MapScreenAccessibility.parseCoordinateOverride(rawZ, defaultSelectedZ, isZ = true)
                onDestinationChange("${sel.regionName}/${nx.toInt()}/${ny.toInt()}/${nz.toInt()}")
            }
            val invalidCoordError = stringResource(UiComponentsR.string.world_map_invalid_coordinate_error)
            val coordXError =
                if (coordXInput.isNotBlank() &&
                    MapScreenAccessibility.parseCoordinateOverrideOrNull(coordXInput, isZ = false) == null
                ) {
                    invalidCoordError
                } else {
                    null
                }
            val coordYError =
                if (coordYInput.isNotBlank() &&
                    MapScreenAccessibility.parseCoordinateOverrideOrNull(coordYInput, isZ = false) == null
                ) {
                    invalidCoordError
                } else {
                    null
                }
            val coordZError =
                if (coordZInput.isNotBlank() &&
                    MapScreenAccessibility.parseCoordinateOverrideOrNull(coordZInput, isZ = true) == null
                ) {
                    invalidCoordError
                } else {
                    null
                }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                AdaptiveCoordinateInputGroup(
                    spacing = 8.dp,
                    xField = { fieldModifier ->
                        ThemedTextField(
                            value = coordXInput,
                            onValueChange = { next ->
                                coordXInput = next
                                updateDestinationFromOverrides(next, coordYInput, coordZInput)
                            },
                            label = { Text(stringResource(UiComponentsR.string.world_map_coord_x)) },
                            isError = coordXError != null,
                            errorMessage = coordXError,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Next,
                            ),
                            modifier = fieldModifier
                                .worldTextInputFocus(host.worldInput)
                                .testTag("map_coord_x_input"),
                        )
                    },
                    yField = { fieldModifier ->
                        ThemedTextField(
                            value = coordYInput,
                            onValueChange = { next ->
                                coordYInput = next
                                updateDestinationFromOverrides(coordXInput, next, coordZInput)
                            },
                            label = { Text(stringResource(UiComponentsR.string.world_map_coord_y)) },
                            isError = coordYError != null,
                            errorMessage = coordYError,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Next,
                            ),
                            modifier = fieldModifier
                                .worldTextInputFocus(host.worldInput)
                                .testTag("map_coord_y_input"),
                        )
                    },
                    zField = { fieldModifier ->
                        ThemedTextField(
                            value = coordZInput,
                            onValueChange = { next ->
                                coordZInput = next
                                updateDestinationFromOverrides(coordXInput, coordYInput, next)
                            },
                            label = { Text(stringResource(UiComponentsR.string.world_map_coord_z)) },
                            isError = coordZError != null,
                            errorMessage = coordZError,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Done,
                            ),
                            modifier = fieldModifier
                                .worldTextInputFocus(host.worldInput)
                                .testTag("map_coord_z_input"),
                        )
                    },
                )
                Text(
                    text = if (selIsSameRegion) {
                        stringResource(UiComponentsR.string.world_map_same_region_altitude_hint, defaultSelectedZ.toInt())
                    } else {
                        stringResource(UiComponentsR.string.world_map_ground_default_hint, defaultSelectedZ.toInt())
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("map_altitude_hint"),
                )
            }
            ThemedButton(
                enabled = isConnected,
                onClick = {
                    val tx = resolvedX
                    val ty = resolvedY
                    val tz = resolvedZ
                    val label = "${sel.regionName} (${tx.toInt()}, ${ty.toInt()}, ${tz.toInt()})"
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                        ) {
                            host.session.teleportByRegionHandle(
                                regionHandle = sel.regionHandle,
                                x = tx,
                                y = ty,
                                z = tz,
                                destinationLabel = label,
                            )
                        }
                    ) {
                        scope.launch { snack.showSnackbar(context.getString(UiComponentsR.string.world_map_teleporting_to, label)) }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_selected_teleport_button"),
            ) {
                Icon(LinkpointIcons.World.TeleportZap, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(UiComponentsR.string.world_map_teleport_to, sel.regionName))
            }
            val regionTrackerState by host.regionTrackerController.state.collectAsStateWithLifecycle()
            val trackedEntry = remember(regionTrackerState.items, sel.regionName) {
                regionTrackerState.entryForRegion(sel.regionName)
            }
            var showTrackDialog by remember(sel.regionName) { mutableStateOf(false) }
            ThemedButton(
                variant = ThemedButtonVariant.OUTLINED,
                onClick = { showTrackDialog = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_selected_track_region_button"),
            ) {
                Icon(
                    imageVector = if (trackedEntry != null) {
                        LinkpointIcons.World.Bookmark
                    } else {
                        LinkpointIcons.World.BookmarkAdd
                    },
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(
                    text = if (trackedEntry != null) {
                        stringResource(UiComponentsR.string.region_tracker_tracked_action)
                    } else {
                        stringResource(UiComponentsR.string.region_tracker_track_region_action)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showTrackDialog) {
                RegionTrackerTrackDialog(
                    title = if (trackedEntry != null) {
                        stringResource(UiComponentsR.string.region_tracker_edit_label_title)
                    } else {
                        stringResource(UiComponentsR.string.region_tracker_track_region_title)
                    },
                    regionName = sel.regionName,
                    initialLabel = trackedEntry?.customLabel.orEmpty(),
                    confirmLabel = stringResource(UiComponentsR.string.world_map_bookmark_save),
                    onDismiss = { showTrackDialog = false },
                    onConfirm = { customLabel ->
                        val result = host.regionTrackerController.trackRegion(
                            regionName = sel.regionName,
                            customLabel = customLabel,
                            gridX = sel.gridX,
                            gridY = sel.gridY,
                        )
                        showTrackDialog = false
                        val message = when (result) {
                            TrackRegionResult.ADDED -> context.getString(
                                UiComponentsR.string.region_tracker_added_status,
                                sel.regionName,
                            )

                            TrackRegionResult.UPDATED -> context.getString(
                                UiComponentsR.string.region_tracker_updated_status,
                                sel.regionName,
                            )

                            TrackRegionResult.LIMIT_REACHED -> context.getString(
                                UiComponentsR.string.region_tracker_limit_reached,
                                regionTrackerState.maxTrackedRegions,
                            )

                            TrackRegionResult.INVALID_NAME -> context.getString(
                                UiComponentsR.string.region_tracker_invalid_region_name,
                            )
                        }
                        scope.launch { snack.showSnackbar(message) }
                    },
                )
            }
        }
    }
}

@Composable
fun MapCoordinateJumpSuggestionRow(
    coordinates: LocalCoordinates,
    regionName: String?,
    isSelectedRegion: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val resolvedRegion = regionName?.takeIf { it.isNotBlank() } ?: "—"
    val subtitle = if (isSelectedRegion) {
        stringResource(UiComponentsR.string.world_map_jump_to_coordinates_selected_region, resolvedRegion)
    } else {
        stringResource(UiComponentsR.string.world_map_jump_to_coordinates_current_region, resolvedRegion)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .background(cs.themedSubtleContainerTint(ContainerTone.PRIMARY))
            .audioClickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = look.densityTokens.screenPadding, vertical = look.densityTokens.rowVerticalPadding)
            .testTag("map_coord_jump_suggestion"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = look.chipShape,
            containerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
            modifier = Modifier.size(36.dp),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = LinkpointIcons.World.TargetCrosshair,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp), // guardrail-allow-literal-spacing: tight micro-gap between suggestion title and region subtitle
        ) {
            Text(
                text = stringResource(
                    UiComponentsR.string.world_map_jump_to_coordinates,
                    coordinates.x,
                    coordinates.y,
                    coordinates.z,
                ),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (showDivider) {
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    }
}

@Composable
fun MapSearchResultRow(
    block: MapBlockInfo,
    isSelected: Boolean,
    minHeight: Dp,
    trailingSpacing: Dp,
    showDivider: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = minHeight)
            .background(
                if (isSelected) cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.16f) else Color.Transparent,
            )
            .audioSelectable(
                selected = isSelected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
            .testTag("map_search_result_${block.x}_${block.y}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = block.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (isSelected) cs.primary else cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${localizedRegionRatingLabel(MapTiles.ratingKind(block.access))} · ${MapScreenAccessibility.formatResidentCount(block.agents).asString()}",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(trailingSpacing),
        ) {
            val nowMs = System.currentTimeMillis()
            RegionHealthBadge(
                block = block,
                fetchedAtMs = nowMs,
                nowMs = nowMs,
                testTag = "map_search_result_health_${block.x}_${block.y}",
            )
            if (isSelected) {
                Icon(
                    imageVector = LinkpointIcons.Status.CheckCircle,
                    contentDescription = stringResource(UiComponentsR.string.world_map_selected_region_cd),
                    tint = cs.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
    if (showDivider) {
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    }
}
