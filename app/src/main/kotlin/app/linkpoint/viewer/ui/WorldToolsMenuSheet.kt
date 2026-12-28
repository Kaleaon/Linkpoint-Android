package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.VisualComfortMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedClickableSurface

private data class WorldToolChipSpec(
    val label: String,
    val icon: ImageVector,
    val selected: Boolean,
    val onClick: () -> Unit,
    val modifier: Modifier = Modifier,
)

@Composable
private fun WorldToolChipGrid(
    chips: List<WorldToolChipSpec>,
    columns: Int,
    modifier: Modifier = Modifier,
) {
    val safeColumns = columns.coerceAtLeast(1)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        chips.chunked(safeColumns).forEach { rowChips ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                rowChips.forEach { chip ->
                    WorldToolGridChip(
                        label = chip.label,
                        icon = chip.icon,
                        selected = chip.selected,
                        onClick = chip.onClick,
                        modifier = Modifier
                            .weight(1f)
                            .then(chip.modifier),
                    )
                }
                repeat(safeColumns - rowChips.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun WorldToolGridChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val containerColor = if (selected) cs.primaryContainer else null
    val contentColor = if (selected) cs.onPrimaryContainer else null
    val borderColor = if (selected) cs.primary else null
    ThemedCard(
        onClick = onClick,
        containerColor = containerColor,
        contentColor = contentColor,
        borderColor = borderColor,
        modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 56.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(
                LocalLinkpointLook.current.densityTokens.listSpacing / 2,
                Alignment.CenterVertically,
            ),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = label,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelMedium.copy(lineHeight = 1.2.em),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WorldToolSafetyPill(
    label: String,
    icon: ImageVector,
    isDestructive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val containerColor = if (isDestructive) cs.errorContainer else cs.secondaryContainer
    val contentColor = if (isDestructive) cs.onErrorContainer else cs.onSecondaryContainer
    val borderColor = if (isDestructive) cs.error else cs.secondary
    ThemedClickableSurface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        contentColor = contentColor,
        borderColor = borderColor,
        modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WorldToolMoreLinkPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedCard(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = LinkpointIcons.Nav.Forward,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorldModalToolSheet(
    onDismissRequest: () -> Unit,
    isToolsMenu: Boolean,
    paneTitleText: String,
    sheetState: SheetState,
    accentColor: Color,
    closeTestTag: String,
    playTransitionSound: Boolean,
    headerFocusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (isToolsMenu) {
        ThemedBottomSheet(
            onDismissRequest = onDismissRequest,
            title = stringResource(R.string.world_tools_sheet_title),
            sheetState = sheetState,
            accentColor = accentColor,
            onClose = onDismissRequest,
            closeTestTag = closeTestTag,
            closeContentDescription = stringResource(R.string.world_tools_close_cd),
            scrollableBody = true,
            playTransitionSound = playTransitionSound,
            playHeaderCloseSound = false,
            headerFocusRequester = headerFocusRequester,
            modifier = modifier,
            archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
            content = content,
        )
    } else {
        ThemedBottomSheet(
            onDismissRequest = onDismissRequest,
            paneTitleText = paneTitleText,
            sheetState = sheetState,
            accentColor = accentColor,
            playTransitionSound = playTransitionSound,
            delegateHeaderFocus = true,
            compactHeightScrollAdaptive = false,
            headerFocusRequester = headerFocusRequester,
            modifier = modifier,
            archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
            content = content,
        )
    }
}

@Composable
internal fun WorldToolsMenuSheetContent(
    avatarPoseEnabled: Boolean,
    aoEnabled: Boolean,
    aoSlotShortLabel: String,
    activeTool: ActiveWorldTool,
    miniMapVisible: Boolean,
    quickTouch: Boolean,
    statsVisible: Boolean,
    lagMeterVisible: Boolean = false,
    pictureInPictureEnabled: Boolean,
    developerMode: Boolean,
    diagnosticPickMode: Boolean,
    rlvaEnabled: Boolean,
    rlvaRestrictionsCount: Int,
    lovenseEnabled: Boolean,
    lovensePanicStopped: Boolean,
    mcpActiveOrKilled: Boolean,
    recentTeleports: List<TeleportHistoryEntry>,
    canTeleportNow: Boolean,
    rlvaTeleportBlocked: Boolean,
    isOffline: Boolean,
    onSelectTool: (ActiveWorldTool) -> Unit,
    onCaptureSnapshot: () -> Unit = {},
    onOpenCameraPresets: () -> Unit = {},
    onOpenWorldMap: () -> Unit = {},
    onOpenShoppingWishlist: () -> Unit = {},
    onDropSpatialPin: () -> Unit = {},
    onToggleMiniMap: () -> Unit,
    onToggleQuickTouch: () -> Unit,
    onTogglePictureInPicture: () -> Unit,
    onToggleStats: () -> Unit,
    onToggleLagMeter: () -> Unit = {},
    onToggleDiagnosticPick: () -> Unit,
    onPanicStopLovense: () -> Unit,
    onTriggerMcpKillSwitch: () -> Unit,
    onOpenMoreDestination: (String) -> Unit,
    onOpenAreaSearch: () -> Unit,
    onOpenDiagnosticsMore: () -> Unit,
    onTeleportHistoryEntry: (TeleportHistoryEntry) -> Unit,
    onOpenFullTeleportHistory: () -> Unit,
    onClose: () -> Unit,
    onHapticChipTap: () -> Unit,
    griefPanicShieldActive: Boolean = false,
    griefGuardIncidentCount: Int = 0,
    visualComfortMode: VisualComfortMode = VisualComfortMode.OFF,
    onToggleGriefPanicShield: () -> Unit = {},
    liveFaceStreaming: Boolean = false,
    onToggleLiveFace: () -> Unit = {},
    lslBridgeActive: Boolean = false,
    complexityXRayEnabled: Boolean = false,
    onToggleComplexityXRay: () -> Unit = {},
    objectBudgetXRayEnabled: Boolean = false,
    onToggleObjectBudgetXRay: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val fontScale = currentEffectiveFontScale()
    var showTeleportHistorySubPanel by remember(activeTool) { mutableStateOf(false) }
    var cameraPhotoExpanded by rememberSaveable { mutableStateOf(false) }
    var avatarAppearanceExpanded by rememberSaveable { mutableStateOf(false) }
    var navigationWorldExpanded by rememberSaveable { mutableStateOf(false) }
    var diagnosticsExpanded by rememberSaveable { mutableStateOf(false) }
    var moreExpanded by rememberSaveable { mutableStateOf(false) }
    val hasSafetyIntegrations = true
    if (showTeleportHistorySubPanel) {
        WorldToolsTeleportHistoryPanel(
            entries = recentTeleports,
            canTeleport = canTeleportNow,
            rlvaBlocked = rlvaTeleportBlocked,
            isOffline = isOffline,
            onBack = { showTeleportHistorySubPanel = false },
            onClose = onClose,
            onTeleport = onTeleportHistoryEntry,
            onOpenFullHistory = onOpenFullTeleportHistory,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val gridColumns = resolveWorldToolsGridColumns(maxWidth, fontScale)
            val cameraPhotoChips = listOf(
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_photo),
                    icon = LinkpointIcons.Media.CameraSnapshot,
                    selected = false,
                    onClick = { onSelectTool(ActiveWorldTool.PHOTOTOOLS) },
                    modifier = Modifier.testTag("world_phototools_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_snapshot),
                    icon = LinkpointIcons.Media.Camera,
                    selected = false,
                    onClick = onCaptureSnapshot,
                    modifier = Modifier.testTag("world_snapshot_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_camera_presets),
                    icon = LinkpointIcons.Media.Video,
                    selected = false,
                    onClick = onOpenCameraPresets,
                    modifier = Modifier.testTag("world_camera_presets_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(
                        if (pictureInPictureEnabled) {
                            R.string.world_tools_pip_on
                        } else {
                            R.string.world_tools_pip
                        },
                    ),
                    icon = LinkpointIcons.Layout.Workspace,
                    selected = pictureInPictureEnabled,
                    onClick = onTogglePictureInPicture,
                    modifier = Modifier.testTag("world_pip_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_terrain_sculpt),
                    icon = LinkpointIcons.World.BuildTools,
                    selected = activeTool == ActiveWorldTool.TERRAIN_SCULPT,
                    onClick = { onSelectTool(ActiveWorldTool.TERRAIN_SCULPT) },
                    modifier = Modifier.testTag("world_terrain_sculpt_chip"),
                ),
            )
            val avatarAppearanceChips = listOf(
                WorldToolChipSpec(
                    label = stringResource(
                        if (avatarPoseEnabled) {
                            R.string.world_tools_poser_on
                        } else {
                            R.string.world_tools_poser
                        },
                    ),
                    icon = LinkpointIcons.Avatar.Stand,
                    selected = avatarPoseEnabled,
                    onClick = { onSelectTool(ActiveWorldTool.POSER) },
                    modifier = Modifier.testTag("world_poser_chip"),
                ),
                WorldToolChipSpec(
                    label = if (aoEnabled) {
                        "${stringResource(R.string.world_tools_ao)} · $aoSlotShortLabel"
                    } else {
                        stringResource(R.string.world_tools_ao)
                    },
                    icon = LinkpointIcons.Avatar.Walk,
                    selected = aoEnabled,
                    onClick = { onSelectTool(ActiveWorldTool.AO) },
                    modifier = Modifier.testTag("world_ao_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.settings_outfits_appearance_outfits),
                    icon = LinkpointIcons.Avatar.Outfit,
                    selected = activeTool == ActiveWorldTool.OUTFITS,
                    onClick = { onSelectTool(ActiveWorldTool.OUTFITS) },
                    modifier = Modifier.testTag("world_outfits_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.settings_outfits_appearance_body_shape),
                    icon = LinkpointIcons.System.SlidersHorizontal,
                    selected = activeTool == ActiveWorldTool.BODY_SHAPE,
                    onClick = { onSelectTool(ActiveWorldTool.BODY_SHAPE) },
                    modifier = Modifier.testTag("world_body_shape_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_gestures_title),
                    icon = LinkpointIcons.Comms.VoiceSpeaking,
                    selected = activeTool == ActiveWorldTool.GESTURES,
                    onClick = { onSelectTool(ActiveWorldTool.GESTURES) },
                    modifier = Modifier.testTag("world_gestures_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(
                        if (liveFaceStreaming) {
                            R.string.world_hud_live_face_on
                        } else {
                            R.string.world_hud_live_face
                        },
                    ),
                    icon = if (liveFaceStreaming) LinkpointIcons.Media.Video else LinkpointIcons.Avatar.Profile,
                    selected = liveFaceStreaming,
                    onClick = onToggleLiveFace,
                    modifier = Modifier.testTag("world_tools_live_face_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_avatar_health),
                    icon = LinkpointIcons.System.PermissionsShield,
                    selected = activeTool == ActiveWorldTool.AVATAR_HEALTH,
                    onClick = { onSelectTool(ActiveWorldTool.AVATAR_HEALTH) },
                    modifier = Modifier.testTag("world_avatar_health_chip"),
                ),
            )
            val spatialPinDropDescription = stringResource(R.string.spatial_pin_drop_cd)
            val navigationWorldChips = listOf(
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_places),
                    icon = LinkpointIcons.World.LocationPlace,
                    selected = activeTool == ActiveWorldTool.PLACES,
                    onClick = { onSelectTool(ActiveWorldTool.PLACES) },
                    modifier = Modifier.testTag("world_places_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_world_map),
                    icon = LinkpointIcons.World.PublicGlobe,
                    selected = false,
                    onClick = onOpenWorldMap,
                    modifier = Modifier.testTag("world_map_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.commerce_wishlist_chip),
                    icon = LinkpointIcons.World.Bookmark,
                    selected = false,
                    onClick = onOpenShoppingWishlist,
                    modifier = Modifier.testTag("world_wishlist_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_teleports),
                    icon = LinkpointIcons.World.Compass,
                    selected = false,
                    onClick = {
                        onHapticChipTap()
                        showTeleportHistorySubPanel = true
                    },
                    modifier = Modifier.testTag("world_teleports_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(
                        if (miniMapVisible) {
                            R.string.world_tools_minimap_on
                        } else {
                            R.string.world_tools_minimap
                        },
                    ),
                    icon = LinkpointIcons.Nav.WorldMap,
                    selected = miniMapVisible,
                    onClick = onToggleMiniMap,
                    modifier = Modifier.testTag("world_minimap_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.spatial_pin_drop_chip),
                    icon = LinkpointIcons.World.LandmarkPin,
                    selected = false,
                    onClick = {
                        onHapticChipTap()
                        onDropSpatialPin()
                    },
                    modifier = Modifier
                        .semantics { contentDescription = spatialPinDropDescription }
                        .testTag("world_tools_drop_pin_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_quick_touch),
                    icon = LinkpointIcons.Action.TouchInteract,
                    selected = quickTouch,
                    onClick = onToggleQuickTouch,
                    modifier = Modifier.testTag("world_quick_touch_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_hud_targets_chip),
                    icon = LinkpointIcons.World.TargetCrosshair,
                    selected = activeTool == ActiveWorldTool.TARGET_PICKER,
                    onClick = { onSelectTool(ActiveWorldTool.TARGET_PICKER) },
                    modifier = Modifier.testTag("world_tools_target_picker_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_command_palette_chip_label),
                    icon = LinkpointIcons.Action.Search,
                    selected = activeTool == ActiveWorldTool.COMMAND_PALETTE,
                    onClick = { onSelectTool(ActiveWorldTool.COMMAND_PALETTE) },
                    modifier = Modifier.testTag("world_tools_command_palette_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(
                        if (lslBridgeActive) {
                            R.string.world_tools_lsl_bridge_active
                        } else {
                            R.string.world_tools_lsl_bridge
                        },
                    ),
                    icon = LinkpointIcons.Avatar.Fly,
                    selected = lslBridgeActive || activeTool == ActiveWorldTool.LSL_BRIDGE,
                    onClick = { onSelectTool(ActiveWorldTool.LSL_BRIDGE) },
                    modifier = Modifier.testTag("world_lsl_bridge_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_quick_routines),
                    icon = LinkpointIcons.System.EffectsSparkle,
                    selected = activeTool == ActiveWorldTool.QUICK_PREFS,
                    onClick = { onSelectTool(ActiveWorldTool.QUICK_PREFS) },
                    modifier = Modifier.testTag("world_quick_routines_chip"),
                ),
            )
            val lagMeterStateDescription = if (lagMeterVisible) {
                stringResource(R.string.world_lag_meter_visible_state)
            } else {
                stringResource(R.string.world_lag_meter_hidden_state)
            }
            val statsStateDescription = if (statsVisible) {
                stringResource(R.string.world_render_stats_visible_state)
            } else {
                stringResource(R.string.world_render_stats_hidden_state)
            }
            val diagnosticsChips = buildList {
                add(
                    WorldToolChipSpec(
                        label = stringResource(
                            if (lagMeterVisible) {
                                R.string.world_tools_lag_meter_on
                            } else {
                                R.string.world_tools_lag_meter
                            },
                        ),
                        icon = LinkpointIcons.System.PerformanceFps,
                        selected = lagMeterVisible,
                        onClick = onToggleLagMeter,
                        modifier = Modifier
                            .semantics { stateDescription = lagMeterStateDescription }
                            .testTag("world_lag_meter_toggle_chip"),
                    ),
                )
                add(
                    WorldToolChipSpec(
                        label = stringResource(
                            if (statsVisible) {
                                R.string.world_tools_stats_on
                            } else {
                                R.string.world_tools_stats
                            },
                        ),
                        icon = LinkpointIcons.System.PerformanceFps,
                        selected = statsVisible,
                        onClick = onToggleStats,
                        modifier = Modifier
                            .semantics { stateDescription = statsStateDescription }
                            .testTag("world_stats_toggle_chip"),
                    ),
                )
                add(
                    WorldToolChipSpec(
                        label = stringResource(R.string.world_tools_cache_assets),
                        icon = LinkpointIcons.System.StorageCache,
                        selected = false,
                        onClick = { onOpenMoreDestination("CACHE") },
                        modifier = Modifier.testTag("world_cache_assets_chip"),
                    ),
                )
                add(
                    WorldToolChipSpec(
                        label = stringResource(R.string.world_hud_complexity_xray_chip),
                        icon = LinkpointIcons.System.PerformanceFps,
                        selected = complexityXRayEnabled,
                        onClick = onToggleComplexityXRay,
                        modifier = Modifier.testTag("world_tools_complexity_xray_chip"),
                    ),
                )
                add(
                    WorldToolChipSpec(
                        label = stringResource(R.string.world_tools_parcel_budget),
                        icon = LinkpointIcons.System.StorageCache,
                        selected = activeTool == ActiveWorldTool.PARCEL_BUDGET,
                        onClick = { onSelectTool(ActiveWorldTool.PARCEL_BUDGET) },
                        modifier = Modifier.testTag("world_tools_parcel_budget_chip"),
                    ),
                )
                add(
                    WorldToolChipSpec(
                        label = stringResource(R.string.world_parcel_budget_xray_toggle),
                        icon = LinkpointIcons.System.PerformanceFps,
                        selected = objectBudgetXRayEnabled,
                        onClick = onToggleObjectBudgetXRay,
                        modifier = Modifier.testTag("world_tools_object_budget_xray_chip"),
                    ),
                )
                add(
                    WorldToolChipSpec(
                        label = stringResource(R.string.world_tools_animation_explorer),
                        icon = LinkpointIcons.Avatar.Animation,
                        selected = activeTool == ActiveWorldTool.ANIMATION_EXPLORER,
                        onClick = { onSelectTool(ActiveWorldTool.ANIMATION_EXPLORER) },
                        modifier = Modifier.testTag("world_animation_explorer_chip"),
                    ),
                )
                add(
                    WorldToolChipSpec(
                        label = stringResource(R.string.world_script_debug_hud_chip),
                        icon = LinkpointIcons.System.BugReport,
                        selected = activeTool == ActiveWorldTool.SCRIPT_DEBUG,
                        onClick = { onSelectTool(ActiveWorldTool.SCRIPT_DEBUG) },
                        modifier = Modifier.testTag("world_script_debug_tools_chip"),
                    ),
                )
                add(
                    WorldToolChipSpec(
                        label = stringResource(R.string.world_world_diagnostics_inspect),
                        icon = LinkpointIcons.World.FocusCamera,
                        selected = diagnosticPickMode,
                        onClick = onToggleDiagnosticPick,
                        modifier = Modifier.testTag("world_inspect_3d_button"),
                    ),
                )
            }
            val quickToolsChips = listOf(
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_photo),
                    icon = LinkpointIcons.Media.CameraSnapshot,
                    selected = activeTool == ActiveWorldTool.PHOTOTOOLS,
                    onClick = { onSelectTool(ActiveWorldTool.PHOTOTOOLS) },
                    modifier = Modifier.testTag("world_quick_phototools_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_snapshot),
                    icon = LinkpointIcons.Media.Camera,
                    selected = false,
                    onClick = onCaptureSnapshot,
                    modifier = Modifier.testTag("world_quick_snapshot_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_places),
                    icon = LinkpointIcons.World.LocationPlace,
                    selected = activeTool == ActiveWorldTool.PLACES,
                    onClick = { onSelectTool(ActiveWorldTool.PLACES) },
                    modifier = Modifier.testTag("world_quick_places_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_hud_targets_chip),
                    icon = LinkpointIcons.World.TargetCrosshair,
                    selected = activeTool == ActiveWorldTool.TARGET_PICKER,
                    onClick = { onSelectTool(ActiveWorldTool.TARGET_PICKER) },
                    modifier = Modifier.testTag("world_quick_target_picker_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_world_map),
                    icon = LinkpointIcons.World.PublicGlobe,
                    selected = false,
                    onClick = onOpenWorldMap,
                    modifier = Modifier.testTag("world_quick_map_chip"),
                ),
                WorldToolChipSpec(
                    label = stringResource(R.string.world_tools_quick_routines),
                    icon = LinkpointIcons.System.EffectsSparkle,
                    selected = activeTool == ActiveWorldTool.QUICK_PREFS,
                    onClick = { onSelectTool(ActiveWorldTool.QUICK_PREFS) },
                    modifier = Modifier.testTag("world_quick_routines_quick_chip"),
                ),
            ).take(MAX_PRIMARY_ACTIONS)
            val moreLinksCount = 4
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("world_tools_bottom_sheet_content"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                // Primary Quick Tools (capped at MAX_PRIMARY_ACTIONS = 6)
                Column(
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    modifier = Modifier.testTag("world_tools_quick_tools"),
                ) {
                    Text(
                        text = stringResource(R.string.world_tools_section_quick_tools),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.semantics { heading() },
                    )
                    WorldToolChipGrid(chips = quickToolsChips, columns = gridColumns)
                }

                // Safety & Integrations (always visible; <= 2 taps from HUD)
                if (hasSafetyIntegrations) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        modifier = Modifier.testTag("world_tools_section_safety"),
                    ) {
                        Text(
                            text = stringResource(R.string.world_tools_section_safety),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.semantics { heading() },
                        )
                        FocusableHorizontalStrip(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            WorldToolSafetyPill(
                                label = when (visualComfortMode) {
                                    VisualComfortMode.OFF -> stringResource(R.string.world_tools_visual_comfort)

                                    VisualComfortMode.COMFORT -> stringResource(
                                        R.string.world_tools_visual_comfort_active,
                                        stringResource(R.string.world_visual_comfort_preset_comfort),
                                    )

                                    VisualComfortMode.STRICT -> stringResource(
                                        R.string.world_tools_visual_comfort_active,
                                        stringResource(R.string.world_visual_comfort_preset_strict),
                                    )
                                },
                                icon = LinkpointIcons.System.PermissionsShield,
                                isDestructive = false,
                                onClick = { onSelectTool(ActiveWorldTool.VISUAL_COMFORT) },
                                modifier = Modifier
                                    .stripFocusableItem()
                                    .testTag("world_visual_comfort_chip"),
                            )
                            WorldToolSafetyPill(
                                label = stringResource(
                                    if (griefPanicShieldActive) {
                                        R.string.world_tools_grief_panic_shield_active
                                    } else {
                                        R.string.world_tools_grief_panic_shield
                                    },
                                ),
                                icon = LinkpointIcons.System.PermissionsShield,
                                isDestructive = true,
                                onClick = onToggleGriefPanicShield,
                                modifier = Modifier
                                    .stripFocusableItem()
                                    .testTag("world_grief_panic_shield_chip"),
                            )
                            if (griefPanicShieldActive || griefGuardIncidentCount > 0) {
                                WorldToolSafetyPill(
                                    label = if (griefGuardIncidentCount > 0) {
                                        stringResource(
                                            R.string.world_tools_grief_quarantine_tray_count,
                                            griefGuardIncidentCount,
                                        )
                                    } else {
                                        stringResource(R.string.world_tools_grief_quarantine_tray)
                                    },
                                    icon = LinkpointIcons.System.PermissionsShield,
                                    isDestructive = false,
                                    onClick = { onSelectTool(ActiveWorldTool.GRIEF_GUARD_TRAY) },
                                    modifier = Modifier
                                        .stripFocusableItem()
                                        .testTag("world_grief_guard_tray_chip"),
                                )
                            }
                            if (rlvaEnabled) {
                                WorldToolSafetyPill(
                                    label = if (rlvaRestrictionsCount == 0) {
                                        stringResource(R.string.world_tools_rlva)
                                    } else {
                                        stringResource(R.string.world_tools_rlva_count, rlvaRestrictionsCount)
                                    },
                                    icon = LinkpointIcons.System.PermissionsShield,
                                    isDestructive = false,
                                    onClick = { onSelectTool(ActiveWorldTool.RLVA_AUDIT) },
                                    modifier = Modifier
                                        .stripFocusableItem()
                                        .testTag("world_rlva_badge"),
                                )
                            }
                            if (lovenseEnabled) {
                                WorldToolSafetyPill(
                                    label = stringResource(
                                        if (lovensePanicStopped) {
                                            R.string.world_tools_lovense_paused
                                        } else {
                                            R.string.world_tools_lovense
                                        },
                                    ),
                                    icon = LinkpointIcons.Media.AudioEqualizer,
                                    isDestructive = false,
                                    onClick = { onSelectTool(ActiveWorldTool.LOVENSE_CONTROL) },
                                    modifier = Modifier
                                        .stripFocusableItem()
                                        .testTag("world_lovense_badge"),
                                )
                                WorldToolSafetyPill(
                                    label = stringResource(R.string.world_tools_panic_stop),
                                    icon = LinkpointIcons.Media.Stop,
                                    isDestructive = true,
                                    onClick = onPanicStopLovense,
                                    modifier = Modifier
                                        .stripFocusableItem()
                                        .testTag("world_lovense_panic_stop_chip"),
                                )
                            }
                            if (mcpActiveOrKilled) {
                                WorldToolSafetyPill(
                                    label = stringResource(R.string.world_tools_kill_switch),
                                    icon = LinkpointIcons.System.PowerDisconnect,
                                    isDestructive = true,
                                    onClick = onTriggerMcpKillSwitch,
                                    modifier = Modifier
                                        .stripFocusableItem()
                                        .testTag("world_mcp_kill_switch_chip"),
                                )
                            }
                        }
                    }
                }

                // Category 1: Camera & Photo (collapsed by default)
                ThemedAccordionSection(
                    title = stringResource(R.string.world_tools_category_camera_photo),
                    icon = LinkpointIcons.Media.Camera,
                    expanded = cameraPhotoExpanded,
                    onToggle = { cameraPhotoExpanded = !cameraPhotoExpanded },
                    count = cameraPhotoChips.size,
                    activeCount = cameraPhotoChips.count { it.selected },
                    activeBadgeTestTag = "world_tools_accordion_active_camera_photo",
                    countBadgeTestTag = "world_tools_accordion_count_camera_photo",
                    modifier = Modifier.testTag("world_tools_accordion_camera_photo"),
                    containerModifier = Modifier.testTag("world_tools_category_camera_photo"),
                ) {
                    WorldToolChipGrid(chips = cameraPhotoChips, columns = gridColumns)
                }

                // Category 2: Avatar & Appearance (collapsed by default)
                ThemedAccordionSection(
                    title = stringResource(R.string.world_tools_category_avatar_appearance),
                    icon = LinkpointIcons.Avatar.Profile,
                    expanded = avatarAppearanceExpanded,
                    onToggle = { avatarAppearanceExpanded = !avatarAppearanceExpanded },
                    count = avatarAppearanceChips.size,
                    activeCount = avatarAppearanceChips.count { it.selected },
                    activeBadgeTestTag = "world_tools_accordion_active_avatar_appearance",
                    countBadgeTestTag = "world_tools_accordion_count_avatar_appearance",
                    modifier = Modifier.testTag("world_tools_accordion_avatar_appearance"),
                    containerModifier = Modifier.testTag("world_tools_category_avatar_appearance"),
                ) {
                    WorldToolChipGrid(chips = avatarAppearanceChips, columns = gridColumns)
                }

                // Category 3: Navigation & World (collapsed by default)
                ThemedAccordionSection(
                    title = stringResource(R.string.world_tools_category_navigation_world),
                    icon = LinkpointIcons.World.Compass,
                    expanded = navigationWorldExpanded,
                    onToggle = { navigationWorldExpanded = !navigationWorldExpanded },
                    count = navigationWorldChips.size,
                    activeCount = navigationWorldChips.count { it.selected },
                    activeBadgeTestTag = "world_tools_accordion_active_navigation_world",
                    countBadgeTestTag = "world_tools_accordion_count_navigation_world",
                    modifier = Modifier.testTag("world_tools_accordion_navigation_world"),
                    containerModifier = Modifier.testTag("world_tools_category_navigation_world"),
                ) {
                    WorldToolChipGrid(chips = navigationWorldChips, columns = gridColumns)
                }

                // Category 4: Diagnostics (collapsed by default)
                ThemedAccordionSection(
                    title = stringResource(R.string.world_tools_category_diagnostics),
                    icon = LinkpointIcons.System.PerformanceFps,
                    expanded = diagnosticsExpanded,
                    onToggle = { diagnosticsExpanded = !diagnosticsExpanded },
                    count = diagnosticsChips.size,
                    activeCount = diagnosticsChips.count { it.selected },
                    activeBadgeTestTag = "world_tools_accordion_active_diagnostics",
                    countBadgeTestTag = "world_tools_accordion_count_diagnostics",
                    modifier = Modifier.testTag("world_tools_accordion_diagnostics"),
                    containerModifier = Modifier.testTag("world_tools_category_diagnostics"),
                ) {
                    WorldToolChipGrid(chips = diagnosticsChips, columns = gridColumns)
                }

                // Category 5: Open in More (collapsed by default; canonical deep links)
                ThemedAccordionSection(
                    title = stringResource(R.string.world_tools_section_more),
                    icon = LinkpointIcons.Nav.Forward,
                    expanded = moreExpanded,
                    onToggle = { moreExpanded = !moreExpanded },
                    count = moreLinksCount,
                    countBadgeTestTag = "world_tools_accordion_count_more",
                    modifier = Modifier.testTag("world_tools_accordion_more"),
                    containerModifier = Modifier.testTag("world_tools_category_more"),
                ) {
                    FocusableHorizontalStrip(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        WorldToolMoreLinkPill(
                            label = stringResource(R.string.world_tools_more_area_search),
                            onClick = onOpenAreaSearch,
                            modifier = Modifier
                                .stripFocusableItem()
                                .testTag("world_area_search_chip"),
                        )
                        WorldToolMoreLinkPill(
                            label = stringResource(R.string.world_tools_more_asset_blacklist),
                            onClick = { onOpenMoreDestination("ASSET_BLACKLIST") },
                            modifier = Modifier
                                .stripFocusableItem()
                                .testTag("world_asset_blacklist_chip"),
                        )
                        if (developerMode) {
                            WorldToolMoreLinkPill(
                                label = stringResource(R.string.world_tools_more_mcp_agent),
                                onClick = { onOpenMoreDestination("MCP_AGENT") },
                                modifier = Modifier
                                    .stripFocusableItem()
                                    .testTag("world_mcp_agent_chip"),
                            )
                            WorldToolMoreLinkPill(
                                label = stringResource(R.string.world_tools_more_diagnostics),
                                onClick = onOpenDiagnosticsMore,
                                modifier = Modifier
                                    .stripFocusableItem()
                                    .testTag("world_diagnostics_more_chip"),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
            }
        }
    }
}
