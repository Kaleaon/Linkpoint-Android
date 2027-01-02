package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.LocalCoordinates
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.MovableFocusController
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun WorldMapFloatingSearchBar(
    destination: String,
    onDestinationChange: (String) -> Unit,
    parsedDestination: SlurlDestination?,
    isConnected: Boolean,
    isSearching: Boolean,
    onFind: () -> Unit,
    onImeSearch: () -> Unit,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
    parsedLocalCoordinates: LocalCoordinates? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val destinationError = if (
        destination.isNotBlank() &&
        parsedDestination == null &&
        parsedLocalCoordinates == null
    ) {
        stringResource(FeatureWorldToolsR.string.world_map_destination_invalid)
    } else {
        null
    }
    val canInvokeFind = (isConnected || parsedLocalCoordinates != null) && destination.isNotBlank() && !isSearching
    ThemedViewportOverlay(
        shape = look.panelShape,
        containerColor = cs.hudOverlaySurface(look),
        modifier = modifier
            .fillMaxWidth()
            .testTag("map_floating_search_bar"),
    ) {
        val innerCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            ThemedTextField(
                value = destination,
                onValueChange = onDestinationChange,
                modifier = Modifier
                    .weight(1f)
                    .then(inputModifier)
                    .linkpointFieldError(destinationError)
                    .testTag("map_destination_input"),
                accessibilityLabel = stringResource(FeatureWorldToolsR.string.world_map_teleport_to_region_or_slurl),
                placeholder = {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_map_teleport_to_region_or_slurl),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingIcon = if (destination.isNotEmpty()) {
                    { WorldMapSearchClearButton(onClear = { onDestinationChange("") }) }
                } else {
                    null
                },
                isError = destinationError != null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (destination.isNotBlank()) onImeSearch()
                    },
                ),
                singleLine = true,
            )
            ThemedIconButton(
                enabled = canInvokeFind,
                onClick = onFind,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_find_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Search,
                    contentDescription = stringResource(FeatureWorldToolsR.string.world_map_find),
                    tint = if (canInvokeFind) {
                        innerCs.primary
                    } else {
                        innerCs.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
fun WorldMapFloatingSearchResultsOverlay(
    isSearching: Boolean,
    searchError: String?,
    searchResults: List<MapBlockInfo>,
    lastSearchQuery: String?,
    selectedTarget: MapTapResult.OnlineRegion?,
    onSelectResult: (MapBlockInfo) -> Unit,
    modifier: Modifier = Modifier,
    parsedLocalCoordinates: LocalCoordinates? = null,
    coordinateJumpRegionName: String? = null,
    isSelectedRegionTarget: Boolean = false,
    onJumpToCoordinates: (LocalCoordinates) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    when {
        parsedLocalCoordinates != null || searchResults.isNotEmpty() -> {
            ThemedViewportOverlay(
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("map_search_results_list"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .adaptiveViewportMaxHeight(
                            viewportFraction = 0.30f,
                            fallbackMaxHeight = 180.dp,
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
                        val isSelected = selectedTarget != null &&
                            selectedTarget.gridX == block.x &&
                            selectedTarget.gridY == block.y
                        MapSearchResultRow(
                            block = block,
                            isSelected = isSelected,
                            minHeight = 48.dp,
                            trailingSpacing = 8.dp,
                            showDivider = idx < searchResults.lastIndex,
                            onClick = { onSelectResult(block) },
                        )
                    }
                }
            }
        }

        isSearching -> {
            ThemedViewportOverlay(
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("map_search_loading"),
            ) {
                val innerCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    SkeletonCardList(
                        count = 2,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_map_searching_regions),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_map_searching_regions),
                        style = MaterialTheme.typography.labelSmall,
                        color = innerCs.onSurfaceVariant,
                    )
                }
            }
        }

        searchError != null -> {
            ThemedViewportOverlay(
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                borderColor = cs.error,
                modifier = modifier.fillMaxWidth(),
            ) {
                ThemedInlineStatusBanner(
                    message = searchError,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.labelSmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("map_search_error"),
                )
            }
        }

        lastSearchQuery != null -> {
            ThemedViewportOverlay(
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                modifier = modifier.fillMaxWidth(),
            ) {
                val innerCs = MaterialTheme.colorScheme
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_map_no_regions_found, lastSearchQuery),
                    style = MaterialTheme.typography.labelSmall,
                    color = innerCs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("map_search_no_results"),
                )
            }
        }
    }
}

@Composable
fun WorldMapAdaptiveZoomStack(
    layout: MapScreenAccessibility.MapZoomStackLayout,
    modifier: Modifier = Modifier,
    showControlsSheet: Boolean = false,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onRecenter: () -> Unit,
    onOpenControls: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val zoomInButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onZoomIn,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_zoom_in"),
        ) {
            Icon(LinkpointIcons.Action.Add, contentDescription = stringResource(FeatureWorldToolsR.string.world_map_action_zoom_in))
        }
    }
    val zoomOutButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onZoomOut,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_zoom_out"),
        ) {
            Icon(LinkpointIcons.Action.Decrease, contentDescription = stringResource(FeatureWorldToolsR.string.world_map_action_zoom_out))
        }
    }
    val recenterButton: @Composable () -> Unit = {
        val innerCs = MaterialTheme.colorScheme
        ThemedIconButton(
            onClick = onRecenter,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_recenter"),
        ) {
            Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = stringResource(FeatureWorldToolsR.string.world_map_recenter_cd), tint = innerCs.primary)
        }
    }
    val controlsButton: @Composable () -> Unit = {
        val innerCs = MaterialTheme.colorScheme
        ThemedIconButton(
            onClick = onOpenControls,
            checked = showControlsSheet,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_controls_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.SlidersHorizontal,
                contentDescription = stringResource(FeatureWorldToolsR.string.world_map_controls_button_cd),
                tint = if (showControlsSheet) innerCs.primary else innerCs.onSurface,
            )
        }
    }

    val look = LocalLinkpointLook.current
    ThemedViewportOverlay(
        modifier = modifier.testTag("map_zoom_stack"),
        shape = look.panelShape,
        containerColor = cs.hudOverlaySurface(look),
    ) {
        when (layout) {
            MapScreenAccessibility.MapZoomStackLayout.VERTICAL -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    zoomInButton()
                    ThemedHorizontalDivider(modifier = Modifier.width(36.dp))
                    zoomOutButton()
                    ThemedHorizontalDivider(modifier = Modifier.width(36.dp))
                    recenterButton()
                    ThemedHorizontalDivider(modifier = Modifier.width(36.dp))
                    controlsButton()
                }
            }

            MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        zoomInButton()
                        zoomOutButton()
                    }
                    ThemedHorizontalDivider(modifier = Modifier.width(84.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        recenterButton()
                        controlsButton()
                    }
                }
            }

            MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    zoomInButton()
                    zoomOutButton()
                    recenterButton()
                    controlsButton()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorldMapControlsSheet(
    mapBlocksLoading: Boolean,
    onRefresh: () -> Unit,
    onJumpToGrid: () -> Unit,
    onOpenLegend: () -> Unit,
    onPanWest: () -> Unit,
    onPanNorth: () -> Unit,
    onPanSouth: () -> Unit,
    onPanEast: () -> Unit,
    onDismiss: () -> Unit,
    onOpenPassport: (() -> Unit)? = null,
) {
    val density = LocalLinkpointDensity.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        scrollableBody = true,
        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
        paneTitleText = stringResource(FeatureWorldToolsR.string.world_map_controls_title),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.listSpacing)
                .padding(bottom = density.sectionSpacing)
                .testTag("map_controls_sheet"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_map_controls_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = contentCs.onSurface,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                ThemedButton(
                    onClick = onRefresh,
                    enabled = !mapBlocksLoading,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("map_refresh_blocks_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(density.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_map_refresh))
                }
                ThemedButton(
                    onClick = onJumpToGrid,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("map_jump_grid_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.Compass,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(density.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_map_jump_dialog_title))
                }
                ThemedButton(
                    onClick = onOpenLegend,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("map_legend_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Layout.Layers,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(density.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_map_legend_title))
                }
                if (onOpenPassport != null) {
                    ThemedButton(
                        onClick = onOpenPassport,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("map_passport_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.World.TravelExplore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.world_map_passport_title))
                    }
                }
            }
            ThemedHorizontalDivider()
            Text(
                text = stringResource(FeatureWorldToolsR.string.enum_movement_control_style_dpad),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurfaceVariant,
            )
            WorldMapDirectionalPanBar(
                onPanWest = onPanWest,
                onPanNorth = onPanNorth,
                onPanSouth = onPanSouth,
                onPanEast = onPanEast,
            )
        }
    }
}

@Composable
fun WorldMapDirectionalPanBar(
    onPanWest: () -> Unit,
    onPanNorth: () -> Unit,
    onPanSouth: () -> Unit,
    onPanEast: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedViewportOverlay(
        modifier = modifier.testTag("map_pan_bar"),
        shape = look.tileShape,
        containerColor = cs.hudOverlaySurface(look),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.Center,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedIconButton(
                onClick = onPanWest,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_west"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronLeft, contentDescription = stringResource(FeatureWorldToolsR.string.world_map_pan_west_cd))
            }
            ThemedIconButton(
                onClick = onPanNorth,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_north"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronUp, contentDescription = stringResource(FeatureWorldToolsR.string.world_map_pan_north_cd))
            }
            ThemedIconButton(
                onClick = onPanSouth,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_south"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronDown, contentDescription = stringResource(FeatureWorldToolsR.string.world_map_pan_south_cd))
            }
            ThemedIconButton(
                onClick = onPanEast,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_east"),
            ) {
                Icon(LinkpointIcons.Nav.ChevronRight, contentDescription = stringResource(FeatureWorldToolsR.string.world_map_pan_east_cd))
            }
        }
    }
}

private val MAP_DESTINATION_BAR_SINGLE_ROW_MIN_WIDTH = 420.dp
private const val MAP_DESTINATION_BAR_STACK_FONT_SCALE = 1.3f

fun shouldStackMapDestinationBar(
    maxWidth: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = maxWidth < MAP_DESTINATION_BAR_SINGLE_ROW_MIN_WIDTH ||
    effectiveFontScale(fontScale, largeTypeEnabled) >= MAP_DESTINATION_BAR_STACK_FONT_SCALE

@Composable
fun MapDestinationBar(
    destination: String,
    onDestinationChange: (String) -> Unit,
    parsedDestination: SlurlDestination?,
    destinationError: String?,
    isConnected: Boolean,
    isSearching: Boolean,
    modifier: Modifier = Modifier,
    onCopySlurl: (() -> Unit)? = null,
    onFind: () -> Unit,
    onTeleport: () -> Unit,
    inputModifier: Modifier = Modifier,
    parsedLocalCoordinates: LocalCoordinates? = null,
) {
    val fontScale = currentEffectiveFontScale()
    val destinationFocusController = remember { MovableFocusController(null) }
    val destinationField = rememberMovableSlot(focusController = destinationFocusController) { fieldModifier ->
        ThemedTextField(
            value = destination,
            onValueChange = onDestinationChange,
            modifier = fieldModifier
                .then(inputModifier)
                .linkpointFieldError(destinationError)
                .testTag("map_destination_input"),
            label = { Text(stringResource(FeatureWorldToolsR.string.world_map_teleport_to_region_or_slurl)) },
            placeholder = { Text(stringResource(FeatureWorldToolsR.string.world_map_region_128_128_30_or)) },
            isError = destinationError != null,
            supportingText = if (destination.isNotBlank()) {
                {
                    Text(
                        text = parsedDestination?.let {
                            stringResource(FeatureWorldToolsR.string.world_map_destination_label, it.toDisplayLabel())
                        } ?: parsedLocalCoordinates?.let {
                            stringResource(FeatureWorldToolsR.string.world_map_jump_to_coordinates, it.x, it.y, it.z)
                        } ?: destinationError.orEmpty(),
                    )
                }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(
                onGo = { if (destination.isNotBlank()) onTeleport() },
            ),
            singleLine = true,
            trailingIcon = onCopySlurl?.let { copyAction ->
                {
                    ThemedIconButton(
                        onClick = copyAction,
                        modifier = Modifier.testTag("map_copy_slurl"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Copy,
                            contentDescription = stringResource(FeatureWorldToolsR.string.world_places_action_copy_slurl),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
        )
    }
    val findButton: @Composable () -> Unit = {
        ThemedButton(
            enabled = (isConnected || parsedLocalCoordinates != null) && destination.isNotBlank() && !isSearching,
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("map_find_button"),
            onClick = onFind,
        ) { Text(stringResource(FeatureWorldToolsR.string.world_map_find)) }
    }
    val goButton: @Composable () -> Unit = {
        ThemedButton(
            enabled = isConnected && destination.isNotBlank(),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("map_teleport_button"),
            onClick = onTeleport,
        ) { Text(stringResource(FeatureWorldToolsR.string.world_map_go)) }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val stackActions = shouldStackMapDestinationBar(
            maxWidth = maxWidth,
            fontScale = fontScale,
        )
        destinationFocusController.onTransitionKey(stackActions)
        if (stackActions) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                destinationField(Modifier.fillMaxWidth())
                ThemedFlowActionRow(
                    horizontalSpacing = 6.dp,
                    verticalSpacing = 6.dp,
                ) {
                    findButton()
                    goButton()
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                destinationField(Modifier.weight(1f))
                findButton()
                goButton()
            }
        }
    }
}
