package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.VisualComfortMode
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

const val WORLD_TOOL_CHIP_ACTIVE_INDICATOR_TAG = "world_tool_chip_active_indicator"
const val WORLD_TOOL_CHIP_ICON_TAG = "world_tool_chip_icon"

private sealed interface WorldToolTileState {
    val isActive: Boolean

    data object Action : WorldToolTileState {
        override val isActive: Boolean = false
    }

    data class Toggle(val checked: Boolean) : WorldToolTileState {
        override val isActive: Boolean get() = checked
    }

    data class Selectable(val selected: Boolean) : WorldToolTileState {
        override val isActive: Boolean get() = selected
    }
}

private data class WorldToolChipSpec(
    val label: String,
    val icon: ImageVector,
    val state: WorldToolTileState,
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
                        state = chip.state,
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
    state: WorldToolTileState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val isActive = state.isActive
    val containerColor = if (isActive) cs.primaryContainer else null
    val contentColor = if (isActive) cs.onPrimaryContainer else null
    val border = if (isActive) {
        look.borderStroke(
            color = cs.primary,
            width = 2.dp,
            containerColor = cs.primaryContainer,
        )
    } else {
        null
    }
    val borderColor = if (isActive) cs.primary else null
    val cardRole = when (state) {
        WorldToolTileState.Action -> Role.Button
        is WorldToolTileState.Toggle -> Role.Switch
        is WorldToolTileState.Selectable -> Role.Button
    }
    val stateSemanticsModifier = when (state) {
        WorldToolTileState.Action -> Modifier

        is WorldToolTileState.Toggle -> Modifier.semantics {
            toggleableState = ToggleableState(state.checked)
        }

        is WorldToolTileState.Selectable -> Modifier.semantics {
            selected = state.selected
        }
    }
    ThemedCard(
        onClick = onClick,
        containerColor = containerColor,
        contentColor = contentColor,
        border = border,
        borderColor = borderColor,
        role = cardRole,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 56.dp)
            .then(stateSemanticsModifier),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(
                LocalLinkpointLook.current.densityTokens.listSpacing / 2,
                Alignment.CenterVertically,
            ),
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier
                        .size(20.dp)
                        .align(Alignment.Center)
                        .testTag(WORLD_TOOL_CHIP_ICON_TAG),
                )
                if (isActive) {
                    Icon(
                        imageVector = LinkpointIcons.Status.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier
                            .size(14.dp)
                            .align(Alignment.TopEnd)
                            .testTag(WORLD_TOOL_CHIP_ACTIVE_INDICATOR_TAG),
                    )
                }
            }
            Text(
                text = label,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelMedium.copy(lineHeight = 1.2.em),
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun WorldToolSafetyPill(
    label: String,
    icon: ImageVector,
    isDestructive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedChip(
        onClick = onClick,
        active = true,
        accent = if (isDestructive) cs.error else cs.secondary,
        shape = MaterialTheme.shapes.large,
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        },
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
    )
}

@Composable
private fun WorldToolMoreLinkPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemedCard(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
    ) {
        val contentCs = MaterialTheme.colorScheme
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
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorldModalToolSheet(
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
            title = stringResource(ViewerResourceBridge.stringResByName("world_tools_sheet_title", "World Tools")),
            sheetState = sheetState,
            accentColor = accentColor,
            onClose = onDismissRequest,
            closeTestTag = closeTestTag,
            closeContentDescription = stringResource(FeatureWorldToolsR.string.world_tools_close_cd),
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
            title = paneTitleText,
            sheetState = sheetState,
            accentColor = accentColor,
            onClose = onDismissRequest,
            closeTestTag = closeTestTag,
            closeContentDescription = stringResource(FeatureWorldToolsR.string.world_tools_close_cd),
            scrollableBody = false,
            playTransitionSound = playTransitionSound,
            playHeaderCloseSound = false,
            compactHeightScrollAdaptive = false,
            headerFocusRequester = headerFocusRequester,
            modifier = modifier,
            archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
            content = content,
        )
    }
}

@Composable
fun WorldToolsMenuSheetContent(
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
    var cameraPhotoExpanded by rememberSaveable { mutableStateOf(false) }
    var avatarAppearanceExpanded by rememberSaveable { mutableStateOf(false) }
    var navigationWorldExpanded by rememberSaveable { mutableStateOf(false) }
    var diagnosticsExpanded by rememberSaveable { mutableStateOf(false) }
    var moreExpanded by rememberSaveable { mutableStateOf(false) }
    val hasSafetyIntegrations = true
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val gridColumns = resolveWorldToolsGridColumns(maxWidth, fontScale)
        val cameraPhotoChips = listOf(
            WorldToolChipSpec(
                label = stringResource(ViewerResourceBridge.stringResByName("world_tools_photo", "Photo")),
                icon = LinkpointIcons.Media.CameraSnapshot,
                state = WorldToolTileState.Action,
                onClick = { onSelectTool(ActiveWorldTool.PHOTOTOOLS) },
                modifier = Modifier.testTag("world_phototools_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(FeatureWorldToolsR.string.world_tools_snapshot),
                icon = LinkpointIcons.Media.Camera,
                state = WorldToolTileState.Action,
                onClick = onCaptureSnapshot,
                modifier = Modifier.testTag("world_snapshot_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(FeatureWorldToolsR.string.world_tools_camera_presets),
                icon = LinkpointIcons.Media.Video,
                state = WorldToolTileState.Action,
                onClick = onOpenCameraPresets,
                modifier = Modifier.testTag("world_camera_presets_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(
                    if (pictureInPictureEnabled) {
                        FeatureWorldToolsR.string.world_tools_pip_on
                    } else {
                        FeatureWorldToolsR.string.world_tools_pip
                    },
                ),
                icon = LinkpointIcons.Layout.Workspace,
                state = WorldToolTileState.Toggle(checked = pictureInPictureEnabled),
                onClick = onTogglePictureInPicture,
                modifier = Modifier.testTag("world_pip_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(FeatureWorldToolsR.string.world_tools_terrain_sculpt),
                icon = LinkpointIcons.World.BuildTools,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.TERRAIN_SCULPT),
                onClick = { onSelectTool(ActiveWorldTool.TERRAIN_SCULPT) },
                modifier = Modifier.testTag("world_terrain_sculpt_chip"),
            ),
        )
        val avatarAppearanceChips = listOf(
            WorldToolChipSpec(
                label = stringResource(
                    if (avatarPoseEnabled) {
                        ViewerResourceBridge.stringResByName("world_tools_poser_on", "Poser · ON")
                    } else {
                        ViewerResourceBridge.stringResByName("world_tools_poser", "Poser")
                    },
                ),
                icon = LinkpointIcons.Avatar.Stand,
                state = WorldToolTileState.Selectable(selected = avatarPoseEnabled),
                onClick = { onSelectTool(ActiveWorldTool.POSER) },
                modifier = Modifier.testTag("world_poser_chip"),
            ),
            WorldToolChipSpec(
                label = if (aoEnabled) {
                    "${stringResource(FeatureWorldToolsR.string.world_tools_ao)} · $aoSlotShortLabel"
                } else {
                    stringResource(FeatureWorldToolsR.string.world_tools_ao)
                },
                icon = LinkpointIcons.Avatar.Walk,
                state = WorldToolTileState.Selectable(selected = aoEnabled),
                onClick = { onSelectTool(ActiveWorldTool.AO) },
                modifier = Modifier.testTag("world_ao_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_outfits", "Outfits")),
                icon = LinkpointIcons.Avatar.Outfit,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.OUTFITS),
                onClick = { onSelectTool(ActiveWorldTool.OUTFITS) },
                modifier = Modifier.testTag("world_outfits_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_body_shape", "Appearance")),
                icon = LinkpointIcons.System.SlidersHorizontal,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.BODY_SHAPE),
                onClick = { onSelectTool(ActiveWorldTool.BODY_SHAPE) },
                modifier = Modifier.testTag("world_body_shape_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(ViewerResourceBridge.stringResByName("world_gestures_title", "Gestures")),
                icon = LinkpointIcons.Comms.VoiceSpeaking,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.GESTURES),
                onClick = { onSelectTool(ActiveWorldTool.GESTURES) },
                modifier = Modifier.testTag("world_gestures_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(
                    if (liveFaceStreaming) {
                        ViewerResourceBridge.stringResByName("world_hud_live_face_on", "Live Face · CAM")
                    } else {
                        ViewerResourceBridge.stringResByName("world_hud_live_face", "Live Face")
                    },
                ),
                icon = if (liveFaceStreaming) LinkpointIcons.Media.Video else LinkpointIcons.Avatar.Profile,
                state = WorldToolTileState.Toggle(checked = liveFaceStreaming),
                onClick = onToggleLiveFace,
                modifier = Modifier.testTag("world_tools_live_face_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(FeatureWorldToolsR.string.world_tools_avatar_health),
                icon = LinkpointIcons.System.PermissionsShield,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.AVATAR_HEALTH),
                onClick = { onSelectTool(ActiveWorldTool.AVATAR_HEALTH) },
                modifier = Modifier.testTag("world_avatar_health_chip"),
            ),
        )
        val spatialPinDropDescription = stringResource(FeatureWorldToolsR.string.spatial_pin_drop_cd)
        val navigationWorldChips = listOf(
            WorldToolChipSpec(
                label = stringResource(ViewerResourceBridge.stringResByName("world_tools_places", "Places")),
                icon = LinkpointIcons.World.LocationPlace,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.PLACES),
                onClick = { onSelectTool(ActiveWorldTool.PLACES) },
                modifier = Modifier.testTag("world_places_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(FeatureWorldToolsR.string.world_tools_world_map),
                icon = LinkpointIcons.World.PublicGlobe,
                state = WorldToolTileState.Action,
                onClick = onOpenWorldMap,
                modifier = Modifier.testTag("world_map_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(ViewerResourceBridge.stringResByName("commerce_wishlist_chip", "Wishlist")),
                icon = LinkpointIcons.World.Bookmark,
                state = WorldToolTileState.Action,
                onClick = onOpenShoppingWishlist,
                modifier = Modifier.testTag("world_wishlist_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(
                    if (miniMapVisible) {
                        FeatureWorldToolsR.string.world_tools_minimap_on
                    } else {
                        ViewerResourceBridge.stringResByName("world_tools_minimap", "Mini-Map")
                    },
                ),
                icon = LinkpointIcons.Nav.WorldMap,
                state = WorldToolTileState.Toggle(checked = miniMapVisible),
                onClick = onToggleMiniMap,
                modifier = Modifier.testTag("world_minimap_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(ViewerResourceBridge.stringResByName("spatial_pin_drop_chip", "Pin")),
                icon = LinkpointIcons.World.LandmarkPin,
                state = WorldToolTileState.Action,
                onClick = {
                    onHapticChipTap()
                    onDropSpatialPin()
                },
                modifier = Modifier
                    .semantics { contentDescription = spatialPinDropDescription }
                    .testTag("world_tools_drop_pin_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(FeatureWorldToolsR.string.world_tools_quick_touch),
                icon = LinkpointIcons.Action.TouchInteract,
                state = WorldToolTileState.Toggle(checked = quickTouch),
                onClick = onToggleQuickTouch,
                modifier = Modifier.testTag("world_quick_touch_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(ViewerResourceBridge.stringResByName("world_hud_targets_chip", "Targets")),
                icon = LinkpointIcons.World.TargetCrosshair,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.TARGET_PICKER),
                onClick = { onSelectTool(ActiveWorldTool.TARGET_PICKER) },
                modifier = Modifier.testTag("world_tools_target_picker_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(ViewerResourceBridge.stringResByName("world_command_palette_chip_label", "Commands")),
                icon = LinkpointIcons.Action.Search,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.COMMAND_PALETTE),
                onClick = { onSelectTool(ActiveWorldTool.COMMAND_PALETTE) },
                modifier = Modifier.testTag("world_tools_command_palette_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(
                    if (lslBridgeActive) {
                        FeatureWorldToolsR.string.world_tools_lsl_bridge_active
                    } else {
                        FeatureWorldToolsR.string.world_tools_lsl_bridge
                    },
                ),
                icon = LinkpointIcons.Avatar.Fly,
                state = WorldToolTileState.Selectable(selected = lslBridgeActive || activeTool == ActiveWorldTool.LSL_BRIDGE),
                onClick = { onSelectTool(ActiveWorldTool.LSL_BRIDGE) },
                modifier = Modifier.testTag("world_lsl_bridge_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(FeatureWorldToolsR.string.world_tools_quick_routines),
                icon = LinkpointIcons.System.EffectsSparkle,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.QUICK_PREFS),
                onClick = { onSelectTool(ActiveWorldTool.QUICK_PREFS) },
                modifier = Modifier.testTag("world_quick_routines_chip"),
            ),
        )
        val diagnosticsChips = buildList {
            add(
                WorldToolChipSpec(
                    label = stringResource(
                        if (lagMeterVisible) {
                            FeatureWorldToolsR.string.world_tools_lag_meter_on
                        } else {
                            ViewerResourceBridge.stringResByName("world_tools_lag_meter", "Lag Meter")
                        },
                    ),
                    icon = LinkpointIcons.System.PerformanceFps,
                    state = WorldToolTileState.Toggle(checked = lagMeterVisible),
                    onClick = onToggleLagMeter,
                    modifier = Modifier.testTag("world_lag_meter_toggle_chip"),
                ),
            )
            add(
                WorldToolChipSpec(
                    label = stringResource(
                        if (statsVisible) {
                            FeatureWorldToolsR.string.world_tools_stats_on
                        } else {
                            FeatureWorldToolsR.string.world_tools_stats
                        },
                    ),
                    icon = LinkpointIcons.System.PerformanceFps,
                    state = WorldToolTileState.Toggle(checked = statsVisible),
                    onClick = onToggleStats,
                    modifier = Modifier.testTag("world_stats_toggle_chip"),
                ),
            )
            add(
                WorldToolChipSpec(
                    label = stringResource(FeatureWorldToolsR.string.world_tools_cache_assets),
                    icon = LinkpointIcons.System.StorageCache,
                    state = WorldToolTileState.Action,
                    onClick = { onOpenMoreDestination("CACHE") },
                    modifier = Modifier.testTag("world_cache_assets_chip"),
                ),
            )
            add(
                WorldToolChipSpec(
                    label = stringResource(ViewerResourceBridge.stringResByName("world_hud_complexity_xray_chip", "ARC X-Ray")),
                    icon = LinkpointIcons.System.PerformanceFps,
                    state = WorldToolTileState.Toggle(checked = complexityXRayEnabled),
                    onClick = onToggleComplexityXRay,
                    modifier = Modifier.testTag("world_tools_complexity_xray_chip"),
                ),
            )
            add(
                WorldToolChipSpec(
                    label = stringResource(FeatureWorldToolsR.string.world_tools_parcel_budget),
                    icon = LinkpointIcons.System.StorageCache,
                    state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.PARCEL_BUDGET),
                    onClick = { onSelectTool(ActiveWorldTool.PARCEL_BUDGET) },
                    modifier = Modifier.testTag("world_tools_parcel_budget_chip"),
                ),
            )
            add(
                WorldToolChipSpec(
                    label = stringResource(FeatureWorldToolsR.string.world_parcel_budget_xray_toggle),
                    icon = LinkpointIcons.System.PerformanceFps,
                    state = WorldToolTileState.Toggle(checked = objectBudgetXRayEnabled),
                    onClick = onToggleObjectBudgetXRay,
                    modifier = Modifier.testTag("world_tools_object_budget_xray_chip"),
                ),
            )
            add(
                WorldToolChipSpec(
                    label = stringResource(FeatureWorldToolsR.string.world_tools_animation_explorer),
                    icon = LinkpointIcons.Avatar.Animation,
                    state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.ANIMATION_EXPLORER),
                    onClick = { onSelectTool(ActiveWorldTool.ANIMATION_EXPLORER) },
                    modifier = Modifier.testTag("world_animation_explorer_chip"),
                ),
            )
            add(
                WorldToolChipSpec(
                    label = stringResource(FeatureWorldToolsR.string.world_script_debug_hud_chip),
                    icon = LinkpointIcons.System.BugReport,
                    state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.SCRIPT_DEBUG),
                    onClick = { onSelectTool(ActiveWorldTool.SCRIPT_DEBUG) },
                    modifier = Modifier.testTag("world_script_debug_tools_chip"),
                ),
            )
            add(
                WorldToolChipSpec(
                    label = stringResource(ViewerResourceBridge.stringResByName("world_world_diagnostics_inspect", "Inspect")),
                    icon = LinkpointIcons.World.FocusCamera,
                    state = WorldToolTileState.Toggle(checked = diagnosticPickMode),
                    onClick = onToggleDiagnosticPick,
                    modifier = Modifier.testTag("world_inspect_3d_button"),
                ),
            )
        }
        val quickToolsChips = listOf(
            WorldToolChipSpec(
                label = stringResource(ViewerResourceBridge.stringResByName("world_tools_photo", "Photo")),
                icon = LinkpointIcons.Media.CameraSnapshot,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.PHOTOTOOLS),
                onClick = { onSelectTool(ActiveWorldTool.PHOTOTOOLS) },
                modifier = Modifier.testTag("world_quick_phototools_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(FeatureWorldToolsR.string.world_tools_snapshot),
                icon = LinkpointIcons.Media.Camera,
                state = WorldToolTileState.Action,
                onClick = onCaptureSnapshot,
                modifier = Modifier.testTag("world_quick_snapshot_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(ViewerResourceBridge.stringResByName("world_tools_places", "Places")),
                icon = LinkpointIcons.World.LocationPlace,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.PLACES),
                onClick = { onSelectTool(ActiveWorldTool.PLACES) },
                modifier = Modifier.testTag("world_quick_places_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(ViewerResourceBridge.stringResByName("world_hud_targets_chip", "Targets")),
                icon = LinkpointIcons.World.TargetCrosshair,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.TARGET_PICKER),
                onClick = { onSelectTool(ActiveWorldTool.TARGET_PICKER) },
                modifier = Modifier.testTag("world_quick_target_picker_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(FeatureWorldToolsR.string.world_tools_world_map),
                icon = LinkpointIcons.World.PublicGlobe,
                state = WorldToolTileState.Action,
                onClick = onOpenWorldMap,
                modifier = Modifier.testTag("world_quick_map_chip"),
            ),
            WorldToolChipSpec(
                label = stringResource(FeatureWorldToolsR.string.world_tools_quick_routines),
                icon = LinkpointIcons.System.EffectsSparkle,
                state = WorldToolTileState.Selectable(selected = activeTool == ActiveWorldTool.QUICK_PREFS),
                onClick = { onSelectTool(ActiveWorldTool.QUICK_PREFS) },
                modifier = Modifier.testTag("world_quick_routines_quick_chip"),
            ),
        ).take(MAX_PRIMARY_ACTIONS)
        val moreLinksCount = if (developerMode) 4 else 2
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
                ThemedSectionTitle(
                    title = stringResource(FeatureWorldToolsR.string.world_tools_section_quick_tools),
                )
                WorldToolChipGrid(chips = quickToolsChips, columns = gridColumns)
            }

            // Safety & Integrations (always visible; <= 2 taps from HUD)
            if (hasSafetyIntegrations) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    modifier = Modifier.testTag("world_tools_section_safety"),
                ) {
                    ThemedSectionTitle(
                        title = stringResource(ViewerResourceBridge.stringResByName("world_tools_section_safety", "Safety & Integrations")),
                    )
                    FocusableHorizontalStrip(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        WorldToolSafetyPill(
                            label = when (visualComfortMode) {
                                VisualComfortMode.OFF -> stringResource(FeatureWorldToolsR.string.world_tools_visual_comfort)

                                VisualComfortMode.COMFORT -> stringResource(
                                    FeatureWorldToolsR.string.world_tools_visual_comfort_active,
                                    stringResource(ViewerResourceBridge.stringResByName("world_visual_comfort_preset_comfort", "Comfort")),
                                )

                                VisualComfortMode.STRICT -> stringResource(
                                    FeatureWorldToolsR.string.world_tools_visual_comfort_active,
                                    stringResource(ViewerResourceBridge.stringResByName("world_visual_comfort_preset_strict", "Strict")),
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
                                    FeatureWorldToolsR.string.world_tools_grief_panic_shield_active
                                } else {
                                    FeatureWorldToolsR.string.world_tools_grief_panic_shield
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
                                        ViewerResourceBridge.stringResByName("world_tools_grief_quarantine_tray_count", "Quarantine (%1\$d)"),
                                        griefGuardIncidentCount,
                                    )
                                } else {
                                    stringResource(FeatureWorldToolsR.string.world_tools_grief_quarantine_tray)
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
                                    stringResource(FeatureWorldToolsR.string.world_tools_rlva)
                                } else {
                                    stringResource(ViewerResourceBridge.stringResByName("world_tools_rlva_count", "RLVa (%1\$d)"), rlvaRestrictionsCount)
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
                                        FeatureWorldToolsR.string.world_tools_lovense_paused
                                    } else {
                                        FeatureWorldToolsR.string.world_tools_lovense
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
                                label = stringResource(FeatureWorldToolsR.string.world_tools_panic_stop),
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
                                label = stringResource(FeatureWorldToolsR.string.world_tools_kill_switch),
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
            val cameraPhotoActiveCount = cameraPhotoChips.count { it.state.isActive }
            ThemedAccordionSection(
                title = stringResource(ViewerResourceBridge.stringResByName("world_tools_category_camera_photo", "Camera & Photo")),
                icon = LinkpointIcons.Media.Camera,
                expanded = cameraPhotoExpanded,
                onToggle = { cameraPhotoExpanded = !cameraPhotoExpanded },
                count = cameraPhotoChips.size,
                activeCount = cameraPhotoActiveCount,
                activeBadgeContentDescription = if (cameraPhotoActiveCount > 0) {
                    pluralStringResource(
                        FeatureWorldToolsR.plurals.world_tools_accordion_active_tools_cd,
                        cameraPhotoActiveCount,
                        cameraPhotoActiveCount,
                    )
                } else {
                    null
                },
                countBadgeContentDescription = pluralStringResource(
                    FeatureWorldToolsR.plurals.world_tools_accordion_total_tools_cd,
                    cameraPhotoChips.size,
                    cameraPhotoChips.size,
                ),
                activeBadgeTestTag = "world_tools_accordion_active_camera_photo",
                countBadgeTestTag = "world_tools_accordion_count_camera_photo",
                modifier = Modifier.testTag("world_tools_accordion_camera_photo"),
                containerModifier = Modifier.testTag("world_tools_category_camera_photo"),
            ) {
                WorldToolChipGrid(chips = cameraPhotoChips, columns = gridColumns)
            }

            // Category 2: Avatar & Appearance (collapsed by default)
            val avatarAppearanceActiveCount = avatarAppearanceChips.count { it.state.isActive }
            ThemedAccordionSection(
                title = stringResource(ViewerResourceBridge.stringResByName("world_tools_category_avatar_appearance", "Avatar & Appearance")),
                icon = LinkpointIcons.Avatar.Profile,
                expanded = avatarAppearanceExpanded,
                onToggle = { avatarAppearanceExpanded = !avatarAppearanceExpanded },
                count = avatarAppearanceChips.size,
                activeCount = avatarAppearanceActiveCount,
                activeBadgeContentDescription = if (avatarAppearanceActiveCount > 0) {
                    pluralStringResource(
                        FeatureWorldToolsR.plurals.world_tools_accordion_active_tools_cd,
                        avatarAppearanceActiveCount,
                        avatarAppearanceActiveCount,
                    )
                } else {
                    null
                },
                countBadgeContentDescription = pluralStringResource(
                    FeatureWorldToolsR.plurals.world_tools_accordion_total_tools_cd,
                    avatarAppearanceChips.size,
                    avatarAppearanceChips.size,
                ),
                activeBadgeTestTag = "world_tools_accordion_active_avatar_appearance",
                countBadgeTestTag = "world_tools_accordion_count_avatar_appearance",
                modifier = Modifier.testTag("world_tools_accordion_avatar_appearance"),
                containerModifier = Modifier.testTag("world_tools_category_avatar_appearance"),
            ) {
                WorldToolChipGrid(chips = avatarAppearanceChips, columns = gridColumns)
            }

            // Category 3: Navigation & World (collapsed by default)
            val navigationWorldActiveCount = navigationWorldChips.count { it.state.isActive }
            ThemedAccordionSection(
                title = stringResource(ViewerResourceBridge.stringResByName("world_tools_category_navigation_world", "Navigation & World")),
                icon = LinkpointIcons.World.Compass,
                expanded = navigationWorldExpanded,
                onToggle = { navigationWorldExpanded = !navigationWorldExpanded },
                count = navigationWorldChips.size,
                activeCount = navigationWorldActiveCount,
                activeBadgeContentDescription = if (navigationWorldActiveCount > 0) {
                    pluralStringResource(
                        FeatureWorldToolsR.plurals.world_tools_accordion_active_tools_cd,
                        navigationWorldActiveCount,
                        navigationWorldActiveCount,
                    )
                } else {
                    null
                },
                countBadgeContentDescription = pluralStringResource(
                    FeatureWorldToolsR.plurals.world_tools_accordion_total_tools_cd,
                    navigationWorldChips.size,
                    navigationWorldChips.size,
                ),
                activeBadgeTestTag = "world_tools_accordion_active_navigation_world",
                countBadgeTestTag = "world_tools_accordion_count_navigation_world",
                modifier = Modifier.testTag("world_tools_accordion_navigation_world"),
                containerModifier = Modifier.testTag("world_tools_category_navigation_world"),
            ) {
                WorldToolChipGrid(chips = navigationWorldChips, columns = gridColumns)
            }

            // Category 4: Diagnostics (developer mode only; collapsed by default)
            if (developerMode) {
                val diagnosticsActiveCount = diagnosticsChips.count { it.state.isActive }
                ThemedAccordionSection(
                    title = stringResource(ViewerResourceBridge.stringResByName("world_tools_category_diagnostics", "Diagnostics")),
                    icon = LinkpointIcons.System.PerformanceFps,
                    expanded = diagnosticsExpanded,
                    onToggle = { diagnosticsExpanded = !diagnosticsExpanded },
                    count = diagnosticsChips.size,
                    activeCount = diagnosticsActiveCount,
                    activeBadgeContentDescription = if (diagnosticsActiveCount > 0) {
                        pluralStringResource(
                            FeatureWorldToolsR.plurals.world_tools_accordion_active_tools_cd,
                            diagnosticsActiveCount,
                            diagnosticsActiveCount,
                        )
                    } else {
                        null
                    },
                    countBadgeContentDescription = pluralStringResource(
                        FeatureWorldToolsR.plurals.world_tools_accordion_total_tools_cd,
                        diagnosticsChips.size,
                        diagnosticsChips.size,
                    ),
                    activeBadgeTestTag = "world_tools_accordion_active_diagnostics",
                    countBadgeTestTag = "world_tools_accordion_count_diagnostics",
                    modifier = Modifier.testTag("world_tools_accordion_diagnostics"),
                    containerModifier = Modifier.testTag("world_tools_category_diagnostics"),
                ) {
                    WorldToolChipGrid(chips = diagnosticsChips, columns = gridColumns)
                }
            }

            // Category 5: Open in More (collapsed by default; canonical deep links)
            ThemedAccordionSection(
                title = stringResource(FeatureWorldToolsR.string.world_tools_section_more),
                icon = LinkpointIcons.Nav.Forward,
                expanded = moreExpanded,
                onToggle = { moreExpanded = !moreExpanded },
                count = moreLinksCount,
                countBadgeContentDescription = pluralStringResource(
                    FeatureWorldToolsR.plurals.world_tools_accordion_more_links_cd,
                    moreLinksCount,
                    moreLinksCount,
                ),
                countBadgeTestTag = "world_tools_accordion_count_more",
                modifier = Modifier.testTag("world_tools_accordion_more"),
                containerModifier = Modifier.testTag("world_tools_category_more"),
            ) {
                FocusableHorizontalStrip(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    WorldToolMoreLinkPill(
                        label = stringResource(ViewerResourceBridge.stringResByName("world_tools_more_area_search", "Area Search")),
                        onClick = onOpenAreaSearch,
                        modifier = Modifier
                            .stripFocusableItem()
                            .testTag("world_area_search_chip"),
                    )
                    WorldToolMoreLinkPill(
                        label = stringResource(FeatureWorldToolsR.string.world_tools_more_asset_blacklist),
                        onClick = { onOpenMoreDestination("ASSET_BLACKLIST") },
                        modifier = Modifier
                            .stripFocusableItem()
                            .testTag("world_asset_blacklist_chip"),
                    )
                    if (developerMode) {
                        WorldToolMoreLinkPill(
                            label = stringResource(FeatureWorldToolsR.string.world_tools_more_mcp_agent),
                            onClick = { onOpenMoreDestination("MCP_AGENT") },
                            modifier = Modifier
                                .stripFocusableItem()
                                .testTag("world_mcp_agent_chip"),
                        )
                        WorldToolMoreLinkPill(
                            label = stringResource(FeatureWorldToolsR.string.world_tools_more_diagnostics),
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
