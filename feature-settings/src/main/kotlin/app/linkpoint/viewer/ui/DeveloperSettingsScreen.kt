package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.diagnostics.RenderMetadataOverlayGroup
import app.linkpoint.core.scene.BeaconCategory
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.diagnostics.BugReportExporter
import app.linkpoint.viewer.diagnostics.BugReportSaveResult
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlin.math.roundToInt

/**
 * Dedicated Developer Settings screen under the main Settings menu.
 *
 * Exposes persistent toggles and live controls for:
 * 1. 3D Diagnostic HUD (`developerModeEnabled` floating "Inspect 3D" tool & raycast inspector + Mouselook self-hide)
 * 2. File Log Export (`bugAutoSaveDownloadsEnabled` auto-export to `Downloads/Linkpoint` + manual session/report exports)
 * 3. Performance Monitor Overlay (`performanceMonitorEnabled` expanded live FPS/frame/VRAM/preloader overlay on 3D view)
 */
@Composable
fun DeveloperSettingsScreen(
    host: ViewerHost,
    onOpenBugReports: () -> Unit = {},
    onOpenMcpAgent: () -> Unit = {},
    onOpenOfflineGrid: () -> Unit = {},
    onOpenGridConsole: () -> Unit = {},
    onOpenDebugSettings: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val paletteKey by host.palette.collectAsStateWithLifecycle()
    val group = Palettes.byKey(paletteKey).family()
    val buttonShape = SettingsThemeStyle.buttonShape(layout)

    val diagnosticHudEnabled by host.developerModeEnabled.collectAsStateWithLifecycle()
    val keypadModeOverride by host.keypadModeOverride.collectAsStateWithLifecycle()
    val keypadMode = LocalKeypadMode.current
    val mouselookSelfVisibility by host.mouselookSelfVisibility.collectAsStateWithLifecycle()
    val showHudsInMouselook by host.showHudsInMouselook.collectAsStateWithLifecycle()
    val renderDebugFilter by host.renderDebugFilter.collectAsStateWithLifecycle()
    val perfMonitorEnabled by host.performanceMonitorEnabled.collectAsStateWithLifecycle()
    val fileLogExportEnabled by host.bugReporter.autoSaveToDownloadsEnabled.collectAsStateWithLifecycle()
    val autoCaptureEnabled by host.bugReporter.autoCaptureEnabled.collectAsStateWithLifecycle()
    val reports by host.bugReporter.reports.collectAsStateWithLifecycle()
    LaunchedEffect(host.bugReporter) {
        host.bugReporter.ensureReportsHydratedAsync()
    }
    val lastExport by host.bugReporter.lastDownloadsExport.collectAsStateWithLifecycle()

    val preloadStats by host.predictivePreloadTelemetry.collectAsStateWithLifecycle()
    val vramBudgetMb by host.vramBudgetMb.collectAsStateWithLifecycle()
    val drawDistanceMeters by host.drawDistanceMeters.collectAsStateWithLifecycle()
    val maxDrawnObjects by host.maxDrawnObjects.collectAsStateWithLifecycle()
    val vsyncMode by host.vsyncMode.collectAsStateWithLifecycle()
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val dynamicResolution by host.dynamicResolutionEnabled.collectAsStateWithLifecycle()

    var exportFeedback by remember { mutableStateOf<String?>(null) }
    var showRegionDebugConsoleSheet by remember { mutableStateOf(false) }
    var showTextureConsoleSheet by remember { mutableStateOf(false) }

    fun handleSaveResult(res: BugReportSaveResult) {
        when (res) {
            is BugReportSaveResult.Saved -> {
                exportFeedback = ctx.getString(ViewerResourceBridge.stringResByName("settings_dev_export_saved", "Saved to %1\$s"), res.locationLabel)
            }

            is BugReportSaveResult.Failed -> {
                exportFeedback = ctx.getString(ViewerResourceBridge.stringResByName("settings_dev_export_failed", "Export failed: %1\$s"), res.reason)
            }
        }
    }

    val diagAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.DIAGNOSTICS, group, cs, lp)
    val perfAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.GRAPHICS, group, cs, lp)
    val exportAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.STORAGE, group, cs, lp)
    val density = LocalLinkpointLook.current.densityTokens

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("developer_settings_screen"),
        contentAlignment = Alignment.TopCenter,
    ) {
        ResponsiveLazyColumn(
            modifier = Modifier.fillMaxSize(),
            maxWidth = 760.dp,
            applyShellOverlayBottomPadding = true,
        ) {
            item(key = "dev_settings_overview_panel") {
                ThemedToolPanel(
                    title = viewerStringResource("shell_dev_overlays_logging_title", "Developer Overlays & Logging"),
                    subtitle = viewerStringResource("shell_dev_overlays_logging_subtitle", "Activate 3D scene diagnostics, file log export, and live performance telemetry"),
                    accentColor = diagAccent,
                    modifier = Modifier.testTag("developer_settings_overview_panel"),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        SettingsAccentBadge(
                            text = stringResource(
                                if (diagnosticHudEnabled) {
                                    ViewerResourceBridge.stringResByName("settings_developer_badge_3d_hud_on", "3D HUD: ON")
                                } else {
                                    ViewerResourceBridge.stringResByName("settings_developer_badge_3d_hud_off", "3D HUD: OFF")
                                },
                            ),
                            accent = if (diagnosticHudEnabled) lp.ok else cs.outline,
                        )
                        SettingsAccentBadge(
                            text = stringResource(
                                if (fileLogExportEnabled) {
                                    ViewerResourceBridge.stringResByName("settings_developer_badge_file_log_export_on", "File Log Export: ON")
                                } else {
                                    ViewerResourceBridge.stringResByName("settings_developer_badge_file_log_export_off", "File Log Export: OFF")
                                },
                            ),
                            accent = if (fileLogExportEnabled) lp.info else cs.outline,
                        )
                        SettingsAccentBadge(
                            text = stringResource(
                                if (perfMonitorEnabled) {
                                    ViewerResourceBridge.stringResByName("settings_developer_badge_perf_overlay_on", "Perf Overlay: ON")
                                } else {
                                    ViewerResourceBridge.stringResByName("settings_developer_badge_perf_overlay_off", "Perf Overlay: OFF")
                                },
                            ),
                            accent = if (perfMonitorEnabled) cs.tertiary else cs.outline,
                        )
                        SettingsAccentBadge(
                            text = stringResource(
                                when (keypadModeOverride) {
                                    KeypadModeOverride.FORCE_OFF -> ViewerResourceBridge.stringResByName("settings_developer_badge_keypad_forced_off", "Keypad Mode: FORCED OFF")

                                    KeypadModeOverride.FORCE_ON -> ViewerResourceBridge.stringResByName("settings_developer_badge_keypad_preview_on", "Keypad Preview: ON")

                                    KeypadModeOverride.AUTO -> if (keypadMode.hardwareDetected) {
                                        ViewerResourceBridge.stringResByName("settings_developer_badge_keypad_hardware_on", "Keypad Hardware: ON")
                                    } else {
                                        ViewerResourceBridge.stringResByName("settings_developer_badge_keypad_preview_off", "Keypad Preview: OFF")
                                    }
                                },
                            ),
                            accent = if (keypadMode.isKeypadActive) lp.ok else cs.outline,
                        )
                    }
                    Text(
                        text = viewerStringResource("settings_developer_settings_changes_apply_immediately_across_the", "Changes apply immediately across the 3D World view and persist between sessions. All exported logs automatically strip passwords, auth tokens, session IDs, capability URLs, and public IPs."),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    ThemedButton(
                        onClick = onOpenMcpAgent,
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("settings_dev_open_mcp_cd", "Open MCP Agent Server control center")) }
                            .testTag("dev_settings_open_mcp_agent_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.System.AutomationBot, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(text = viewerStringResource("more_mcp_agent_label", "MCP Agent Server"))
                    }
                    ThemedButton(
                        onClick = onOpenDebugSettings,
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("debug_settings_open_cd", "Open searchable Debug Settings inspector")) }
                            .testTag("dev_settings_open_debug_settings_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Action.BuildTools, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(text = viewerStringResource("debug_settings_open_btn", "Debug Settings"))
                    }
                }
            }

            item(key = "dev_settings_3d_hud_panel") {
                ThemedToolPanel(
                    title = viewerStringResource("shell_dev_3d_hud_title", "3D Diagnostic HUD"),
                    subtitle = stringResource(
                        if (diagnosticHudEnabled) ViewerResourceBridge.stringResByName("shell_dev_3d_hud_active_subtitle", "Floating Inspect 3D overlay active on World view") else ViewerResourceBridge.stringResByName("shell_dev_3d_hud_hidden_subtitle", "Hidden on World view"),
                    ),
                    accentColor = diagAccent,
                    modifier = Modifier.testTag("dev_settings_3d_hud_panel"),
                ) {
                    ThemedSwitchRow(
                        title = viewerStringResource("settings_dev_activate_3d_hud", "Activate 3D Diagnostic HUD"),
                        summary = stringResource(
                            if (diagnosticHudEnabled) ViewerResourceBridge.stringResByName("shell_dev_3d_hud_enabled_summary", "Enabled — shows the floating Inspect 3D HUD button for Tap-to-Inspect, layer isolation, mesh integrity checks, and Self-Diagnostic Sweep.") else ViewerResourceBridge.stringResByName("shell_dev_3d_hud_disabled_summary", "Disabled — hides the 3D object inspector, layer isolation filters, and Self-Diagnostic HUD from the World view."),
                        ),
                        checked = diagnosticHudEnabled,
                        onCheckedChange = { host.setDeveloperModeEnabled(it) },
                        modifier = Modifier.testTag("dev_settings_3d_hud_toggle"),
                    )
                    MouselookVisibilitySelector(
                        selected = mouselookSelfVisibility,
                        onSelect = host::setMouselookSelfVisibility,
                        testTagPrefix = "dev_settings_mouselook_visibility",
                    )
                    val mouselookHudOnOffState =
                        viewerStringResource("world_always_run_state_on", "On") to viewerStringResource("world_always_run_state_off", "Off")
                    ThemedSwitchRow(
                        title = viewerStringResource("settings_show_huds_in_mouselook_title", "Show HUDs in mouselook"),
                        summary = viewerStringResource("settings_show_huds_in_mouselook_summary", "Keep worn HUD attachments visible and interactive during first-person Mouselook unless blocked by RLVa."),
                        checked = showHudsInMouselook,
                        onCheckedChange = host::setShowHudsInMouselook,
                        modifier = Modifier
                            .semantics(mergeDescendants = true) {
                                stateDescription = if (showHudsInMouselook) mouselookHudOnOffState.first else mouselookHudOnOffState.second
                            }
                            .testTag("dev_settings_show_huds_in_mouselook_toggle"),
                    )
                }
            }

            item(key = "dev_settings_keypad_mode_panel") {
                ThemedToolPanel(
                    title = viewerStringResource("shell_dev_keypad_mode_title", "Keypad / Flip-Phone Preview"),
                    subtitle = stringResource(
                        when (keypadModeOverride) {
                            KeypadModeOverride.FORCE_ON -> ViewerResourceBridge.stringResByName("shell_dev_keypad_mode_active_subtitle", "Forcing compact bottom-tab navigation and SoftKeyBar")

                            KeypadModeOverride.FORCE_OFF -> ViewerResourceBridge.stringResByName("shell_dev_keypad_mode_forced_off_subtitle", "Keypad mode forced off — standard touch navigation active")

                            KeypadModeOverride.AUTO -> if (keypadMode.hardwareDetected) {
                                ViewerResourceBridge.stringResByName("shell_dev_keypad_mode_hardware_subtitle", "Hardware keypad detected — compact bottom-tab navigation and SoftKeyBar active")
                            } else {
                                ViewerResourceBridge.stringResByName("shell_dev_keypad_mode_inactive_subtitle", "Automatic hardware detection")
                            }
                        },
                    ),
                    accentColor = diagAccent,
                    modifier = Modifier.testTag("dev_settings_keypad_mode_panel"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dev_settings_keypad_mode_toggle"),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Text(
                            text = viewerStringResource("shell_dev_keypad_mode_switch_title", "Force Keypad / Flip-Phone Mode"),
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurface,
                        )
                        Text(
                            text = stringResource(
                                when (keypadModeOverride) {
                                    KeypadModeOverride.FORCE_ON -> ViewerResourceBridge.stringResByName("shell_dev_keypad_mode_enabled_summary", "Enabled — simulates a non-touch flip phone with forced compact bottom tabs and bottom soft-key hints.")

                                    KeypadModeOverride.FORCE_OFF -> ViewerResourceBridge.stringResByName("shell_dev_keypad_mode_forced_off_summary", "Force Off — disables compact bottom-tab forcing and SoftKeyBar even when keypad hardware is reported.")

                                    KeypadModeOverride.AUTO -> if (keypadMode.hardwareDetected) {
                                        ViewerResourceBridge.stringResByName("shell_dev_keypad_mode_hardware_summary", "Hardware keypad active — compact bottom tabs and soft-key hints stay enabled even with the preview override off.")
                                    } else {
                                        ViewerResourceBridge.stringResByName("shell_dev_keypad_mode_disabled_summary", "Disabled — follows hardware touchscreen, D-pad, and 12-key configuration automatically.")
                                    }
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                        ThemedFlowActionRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectableGroup(),
                        ) {
                            for (mode in KeypadModeOverride.entries) {
                                val label = when (mode) {
                                    KeypadModeOverride.AUTO -> viewerStringResource("shell_dev_keypad_mode_option_auto", "Auto")
                                    KeypadModeOverride.FORCE_ON -> viewerStringResource("shell_dev_keypad_mode_option_force_on", "Force On")
                                    KeypadModeOverride.FORCE_OFF -> viewerStringResource("shell_dev_keypad_mode_option_force_off", "Force Off")
                                }
                                ThemedChip(
                                    selected = keypadModeOverride == mode,
                                    onClick = { host.setKeypadModeOverride(mode) },
                                    label = { Text(label) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("dev_settings_keypad_mode_${mode.storageKey}"),
                                )
                            }
                        }
                    }
                }
            }

            item(key = "dev_settings_beacons_panel") {
                ThemedToolPanel(
                    title = viewerStringResource("world_beacons_highlights_section", "Beacons & Highlights"),
                    subtitle = viewerStringResource("world_beacons_highlights_subtitle", "Highlight transparent surfaces and locate scripted, physical, sound, particle, or media objects in 3D"),
                    accentColor = diagAccent,
                    modifier = Modifier.testTag("dev_settings_beacons_panel"),
                ) {
                    ThemedSwitchRow(
                        title = viewerStringResource("world_wireframe_mode_title", "Wireframe Mode"),
                        summary = viewerStringResource("world_wireframe_mode_summary", "Draw triangle edges for meshes and prims"),
                        checked = renderDebugFilter.showWireframe,
                        onCheckedChange = host::setShowWireframe,
                        modifier = Modifier.testTag("dev_settings_wireframe_mode_toggle"),
                    )
                    ThemedSwitchRow(
                        title = viewerStringResource("world_physics_shapes_title", "Physics Shapes"),
                        summary = viewerStringResource("world_physics_shapes_summary", "Load and show exact collision hulls in range"),
                        checked = renderDebugFilter.showPhysicsShapes,
                        onCheckedChange = host::setShowPhysicsShapes,
                        modifier = Modifier.testTag("dev_settings_physics_shapes_toggle"),
                    )
                    if (renderDebugFilter.showPhysicsShapes) {
                        PhysicsShapesLegendRow(
                            modifier = Modifier.testTag("dev_settings_physics_legend"),
                        )
                        ThemedLabeledSlider(
                            label = viewerStringResource("world_physics_range_label", "Physics Range"),
                            value = renderDebugFilter.physicsOverlayRangeMeters,
                            onValueChange = host::setPhysicsOverlayRangeMeters,
                            valueRange = RenderDebugFilter.MIN_PHYSICS_OVERLAY_RANGE_METERS..RenderDebugFilter.MAX_PHYSICS_OVERLAY_RANGE_METERS,
                            unit = SliderValueUnit.METERS,
                            valueFormatter = { "${it.roundToInt()} m" },
                            sliderModifier = Modifier.testTag("dev_settings_physics_range_slider"),
                        )
                        ThemedLabeledSlider(
                            label = viewerStringResource("world_physics_opacity_label", "Physics Opacity"),
                            value = renderDebugFilter.physicsOverlayOpacity,
                            onValueChange = host::setPhysicsOverlayOpacity,
                            valueRange = RenderDebugFilter.MIN_PHYSICS_OVERLAY_OPACITY..RenderDebugFilter.MAX_PHYSICS_OVERLAY_OPACITY,
                            unit = SliderValueUnit.PERCENT,
                            valueFormatter = { "${(it * 100f).roundToInt()}%" },
                            sliderModifier = Modifier.testTag("dev_settings_physics_opacity_slider"),
                        )
                    }
                    ThemedSwitchRow(
                        title = viewerStringResource("world_show_object_updates_title", "Show Object Updates"),
                        summary = viewerStringResource(
                            "world_show_object_updates_summary",
                            "Flash rising 3D blips for terse, full, kill, and material updates",
                        ),
                        checked = renderDebugFilter.showObjectUpdates,
                        onCheckedChange = host::setShowObjectUpdates,
                        modifier = Modifier.testTag("dev_settings_show_object_updates_toggle"),
                    )
                    if (renderDebugFilter.showObjectUpdates) {
                        ObjectUpdatesLegendRow(
                            modifier = Modifier.testTag("dev_settings_object_updates_legend"),
                        )
                    }
                    ThemedSwitchRow(
                        title = viewerStringResource("world_highlight_transparent_title", "Highlight Transparent"),
                        summary = viewerStringResource("world_highlight_transparent_summary", "Tint invisible and semi-transparent prim and mesh faces in translucent red"),
                        checked = renderDebugFilter.highlightTransparent,
                        onCheckedChange = host::setHighlightTransparent,
                        modifier = Modifier.testTag("dev_settings_highlight_transparent_toggle"),
                    )
                    val categoryRows = listOf(
                        BeaconCategory.SCRIPTED to ViewerResourceBridge.stringResByName("world_beacon_scripted_title", "Scripted Beacons"),
                        BeaconCategory.TOUCH_SCRIPTED to ViewerResourceBridge.stringResByName("world_beacon_touch_scripted_title", "Touch-Scripted Beacons"),
                        BeaconCategory.PHYSICAL to ViewerResourceBridge.stringResByName("world_beacon_physical_title", "Physical Beacons"),
                        BeaconCategory.SOUND to ViewerResourceBridge.stringResByName("world_beacon_sound_title", "Sound Source Beacons"),
                        BeaconCategory.PARTICLE to ViewerResourceBridge.stringResByName("world_beacon_particle_title", "Particle Source Beacons"),
                        BeaconCategory.MEDIA to ViewerResourceBridge.stringResByName("world_beacon_media_title", "Media Source Beacons"),
                    )
                    for ((category, titleRes) in categoryRows) {
                        ThemedSwitchRow(
                            title = stringResource(titleRes),
                            checked = renderDebugFilter.isBeaconCategoryEnabled(category),
                            onCheckedChange = { enabled -> host.setBeaconCategoryEnabled(category, enabled) },
                            modifier = Modifier.testTag("dev_settings_beacon_${category.name.lowercase()}_toggle"),
                        )
                    }
                    ThemedLabeledSlider(
                        label = viewerStringResource("world_beacon_range_label", "Beacon Range"),
                        value = renderDebugFilter.beaconRangeMeters,
                        onValueChange = host::setBeaconRangeMeters,
                        valueRange = RenderDebugFilter.MIN_BEACON_RANGE_METERS..RenderDebugFilter.MAX_BEACON_RANGE_METERS,
                        unit = SliderValueUnit.METERS,
                        valueFormatter = { "${it.roundToInt()} m" },
                        sliderModifier = Modifier.testTag("dev_settings_beacon_range_slider"),
                    )
                    ThemedLabeledSlider(
                        label = viewerStringResource("world_beacon_width_label", "Beacon Width"),
                        value = renderDebugFilter.beaconWidthMeters,
                        onValueChange = host::setBeaconWidthMeters,
                        valueRange = RenderDebugFilter.MIN_BEACON_WIDTH_METERS..RenderDebugFilter.MAX_BEACON_WIDTH_METERS,
                        unit = SliderValueUnit.METERS,
                        valueFormatter = { "${(it * 100f).roundToInt()} cm" },
                        sliderModifier = Modifier.testTag("dev_settings_beacon_width_slider"),
                    )
                    if (renderDebugFilter.hasActiveDiagnosticOverlays) {
                        val clearOverlaysCd = viewerStringResource("world_clear_overlays_cd", "Clear all active category beacons and transparent highlights")
                        ThemedButton(
                            onClick = { host.clearDiagnosticOverlays() },
                            shape = buttonShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = clearOverlaysCd }
                                .testTag("dev_settings_clear_overlays_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text(text = viewerStringResource("world_clear_overlays_chip", "Clear Overlays"))
                        }
                    }
                }
            }

            item(key = "dev_settings_render_metadata_panel") {
                ThemedToolPanel(
                    title = viewerStringResource("world_render_metadata_section_title", "Render Metadata"),
                    subtitle = viewerStringResource("world_render_metadata_section_subtitle", "On-demand 3D wireframe overlays and projected technical badges for geometry, rigging, lighting, and performance"),
                    accentColor = diagAccent,
                    modifier = Modifier.testTag("dev_settings_render_metadata_panel"),
                ) {
                    val groupedOverlays = listOf(
                        RenderMetadataOverlayGroup.GEOMETRY to ViewerResourceBridge.stringResByName("world_render_metadata_group_geometry", "Geometry"),
                        RenderMetadataOverlayGroup.AVATAR_RIGGING to ViewerResourceBridge.stringResByName("world_render_metadata_group_avatar_rigging", "Avatar Rigging"),
                        RenderMetadataOverlayGroup.LIGHTING_AND_PROBES to ViewerResourceBridge.stringResByName("world_render_metadata_group_lighting_probes", "Lighting & Probes"),
                        RenderMetadataOverlayGroup.PERFORMANCE_AND_TEXTURES to ViewerResourceBridge.stringResByName("world_render_metadata_group_performance_textures", "Performance & Textures"),
                    )
                    for ((group, groupTitleRes) in groupedOverlays) {
                        Text(
                            text = stringResource(groupTitleRes),
                            style = MaterialTheme.typography.labelLarge,
                            color = diagAccent,
                            modifier = Modifier
                                .padding(top = density.compactSpacing, bottom = 2.dp)
                                .testTag("dev_settings_render_metadata_group_${group.name.lowercase()}"),
                        )
                        for (overlay in RenderMetadataOverlay.entries) {
                            if (overlay.group != group) continue
                            val (titleRes, summaryRes) = renderMetadataStringPair(overlay)
                            ThemedSwitchRow(
                                title = stringResource(titleRes),
                                summary = stringResource(summaryRes),
                                checked = renderDebugFilter.isRenderMetadataEnabled(overlay),
                                onCheckedChange = { enabled ->
                                    host.setRenderMetadataOverlayEnabled(overlay, enabled)
                                },
                                modifier = Modifier.testTag(
                                    "dev_settings_render_metadata_${overlay.name.lowercase()}_toggle",
                                ),
                            )
                        }
                    }
                    ThemedLabeledSlider(
                        label = viewerStringResource("world_render_metadata_range_label", "Metadata Range"),
                        value = renderDebugFilter.renderMetadataRangeMeters,
                        onValueChange = host::setRenderMetadataRangeMeters,
                        valueRange = RenderDebugFilter.MIN_RENDER_METADATA_RANGE_METERS..RenderDebugFilter.MAX_RENDER_METADATA_RANGE_METERS,
                        unit = SliderValueUnit.METERS,
                        valueFormatter = { "${it.roundToInt()} m" },
                        sliderModifier = Modifier.testTag("dev_settings_render_metadata_range_slider"),
                    )
                    if (renderDebugFilter.hasActiveRenderMetadataOverlays) {
                        val clearOverlaysCd = viewerStringResource("world_clear_overlays_cd", "Clear all active category beacons and transparent highlights")
                        ThemedButton(
                            onClick = { host.clearDiagnosticOverlays() },
                            shape = buttonShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = clearOverlaysCd }
                                .testTag("dev_settings_render_metadata_clear_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text(text = viewerStringResource("world_clear_overlays_chip", "Clear Overlays"))
                        }
                    }
                }
            }

            item(key = "dev_settings_perf_panel") {
                ThemedToolPanel(
                    title = viewerStringResource("shell_dev_perf_overlay_title", "Performance Monitor Overlay"),
                    subtitle = stringResource(
                        if (perfMonitorEnabled) ViewerResourceBridge.stringResByName("shell_dev_perf_overlay_enabled_subtitle", "Live renderer & memory HUD enabled on World view") else ViewerResourceBridge.stringResByName("shell_dev_perf_overlay_disabled_subtitle", "Uses World Tools Stats toggle (hidden by default)"),
                    ),
                    accentColor = perfAccent,
                    modifier = Modifier.testTag("dev_settings_perf_panel"),
                ) {
                    ThemedSwitchRow(
                        title = viewerStringResource("settings_dev_activate_perf_overlay", "Activate Performance Monitor Overlay"),
                        summary = stringResource(
                            if (perfMonitorEnabled) ViewerResourceBridge.stringResByName("shell_dev_perf_overlay_enabled_summary", "Enabled — overlays real-time FPS, frame time (ms), drawn/culled object counts, VRAM budget usage, GPU skinning, and mipmap preloading on World view.") else ViewerResourceBridge.stringResByName("shell_dev_perf_overlay_disabled_summary", "Disabled — compact stats remain hidden unless turned on via World Tools → Stats."),
                        ),
                        checked = perfMonitorEnabled,
                        onCheckedChange = { host.setPerformanceMonitorEnabled(it) },
                        modifier = Modifier.testTag("dev_settings_perf_monitor_toggle"),
                    )
                    ThemedSurface(
                        containerColor = cs.surfaceContainerLow,
                        border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dev_settings_perf_live_summary"),
                    ) {
                        Column(
                            modifier = Modifier.padding(density.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                        ) {
                            Text(
                                text = viewerStringResource("settings_developer_settings_configured_render_profile", "Configured Render Profile"),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurface,
                            )
                            Text(
                                text = viewerStringResource("settings_developer_settings_v_sync_draw_m_objs", "V-Sync: %1\$s · Draw: %2\$sm / %3\$s objs · VRAM cap: %4\$sMB", vsyncMode.label, drawDistanceMeters.toInt(), maxDrawnObjects, vramBudgetMb),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                                color = cs.onSurfaceVariant,
                            )
                            val onLabel = viewerStringResource("world_always_run_state_on", "On")
                            val offLabel = viewerStringResource("settings_cellular_data_saver_mode_off", "Off")
                            Text(
                                text = viewerStringResource(
                                    "settings_developer_settings_dynres_eco_preload_queued_ready",
                                    "DynRes=%1\$s · Eco=%2\$s · Preload=%3\$s queued / %4\$s ready / %5\$s full",
                                    if (dynamicResolution) onLabel else offLabel,
                                    if (batterySaver) onLabel else offLabel,
                                    preloadStats.totalMipsQueued,
                                    preloadStats.totalMipsDecoded,
                                    preloadStats.totalMipsUpgraded,
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                    ThemedButton(
                        onClick = { showTextureConsoleSheet = true },
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("texture_console_open_cd", "Open live Texture Console")) }
                            .testTag("dev_open_texture_console_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Inventory.Texture, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(viewerStringResource("texture_console_open_btn", "Open Texture Console"))
                    }
                }
            }

            item(key = "dev_settings_file_log_panel") {
                val exportModeLabel = stringResource(
                    if (fileLogExportEnabled) ViewerResourceBridge.stringResByName("shell_dev_auto_export_on", "Auto-export ON") else ViewerResourceBridge.stringResByName("shell_dev_manual_export", "Manual export"),
                )
                ThemedToolPanel(
                    title = viewerStringResource("shell_dev_file_log_export_title", "File Log Export"),
                    subtitle = viewerPluralStringResource("shell_dev_file_log_export_subtitle", "%1\$d stored report · %2\$s", "%1\$d stored reports · %2\$s", reports.size, reports.size, exportModeLabel),
                    accentColor = exportAccent,
                    modifier = Modifier.testTag("dev_settings_file_log_panel"),
                ) {
                    ThemedSwitchRow(
                        title = viewerStringResource("settings_dev_activate_file_log_export", "Activate File Log Export to Downloads"),
                        summary = if (fileLogExportEnabled) {
                            viewerStringResource("shell_dev_file_log_enabled_summary", "Enabled — automatically writes sanitized Markdown logs & crash reports to Downloads/%1\$s (zero storage permissions needed).", BugReportExporter.DOWNLOADS_SUBFOLDER)
                        } else {
                            viewerStringResource("shell_dev_file_log_disabled_summary", "Disabled — logs stay in app-private storage unless you export them manually below.")
                        },
                        checked = fileLogExportEnabled,
                        onCheckedChange = { host.bugReporter.setAutoSaveToDownloadsEnabled(it) },
                        modifier = Modifier.testTag("dev_settings_file_log_export_toggle"),
                    )
                    ThemedSwitchRow(
                        title = viewerStringResource("settings_dev_auto_crash_capture", "Automatic Crash & Error Capture"),
                        summary = stringResource(
                            if (autoCaptureEnabled) ViewerResourceBridge.stringResByName("shell_dev_auto_capture_enabled_summary", "Enabled — records fatal crashes, native exits/ANRs, coroutine failures, and shader compile errors.") else ViewerResourceBridge.stringResByName("shell_dev_auto_capture_disabled_summary", "Disabled — only manual exports and feedback reports are recorded."),
                        ),
                        checked = autoCaptureEnabled,
                        onCheckedChange = { host.bugReporter.setAutoCaptureEnabled(it) },
                        modifier = Modifier.testTag("dev_settings_auto_capture_toggle"),
                    )
                    ThemedButton(
                        onClick = {
                            val extraLines = listOf(
                                "3D Diagnostic HUD=$diagnosticHudEnabled, Performance Overlay=$perfMonitorEnabled, Mouselook Self Visibility=${mouselookSelfVisibility.name}",
                                "DrawDistance=${drawDistanceMeters.toInt()}m, MaxDrawn=$maxDrawnObjects, VSync=${vsyncMode.label}, DynRes=$dynamicResolution, BatterySaver=$batterySaver",
                                "VRAMBudget=${vramBudgetMb}MB, Preload(queued=${preloadStats.totalMipsQueued}, ready=${preloadStats.totalMipsDecoded}, upgraded=${preloadStats.totalMipsUpgraded})",
                            )
                            handleSaveResult(host.bugReporter.exportSessionLogToDownloads(ctx, extraLines))
                        },
                        shape = buttonShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = cs.secondaryContainer,
                            contentColor = cs.onSecondaryContainer,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("settings_dev_export_session_log_cd", "Export current session and telemetry log file to Downloads")) }
                            .testTag("dev_settings_export_session_log_button"),
                        variant = ThemedButtonVariant.TONAL,
                    ) {
                        Icon(LinkpointIcons.Inventory.Notecard, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(viewerStringResource("settings_developer_settings_export_session_telemetry_log_to", "Export Session & Telemetry Log to Downloads"))
                    }
                    ThemedButton(
                        enabled = reports.isNotEmpty(),
                        onClick = {
                            handleSaveResult(host.bugReporter.saveAllReportsToDownloads(ctx))
                        },
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("settings_dev_export_bug_reports_cd", "Export all captured bug reports to Downloads")) }
                            .testTag("dev_settings_export_all_reports_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Action.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(viewerStringResource("settings_developer_settings_export_all_bug_reports_to", "Export All Bug Reports to Downloads (%1\$s)", reports.size))
                    }
                    ThemedButton(
                        onClick = onOpenBugReports,
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("settings_dev_open_bug_reports_cd", "Open full Bug Reports and shader diagnostics view")) }
                            .testTag("dev_settings_open_bug_reports_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.System.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(viewerStringResource("settings_developer_settings_open_full_bug_reports_filamat", "Open Full Bug Reports & .filamat Diagnostics"))
                    }
                    ThemedButton(
                        onClick = onOpenOfflineGrid,
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("settings_dev_open_offline_grid_cd", "Open Offline Grid sandbox host controls")) }
                            .testTag("dev_open_offline_grid_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.System.Database, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(viewerStringResource("dev_open_offline_grid", "Open Offline Grid Sandbox"))
                    }
                    ThemedButton(
                        onClick = onOpenGridConsole,
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("settings_dev_open_telemetry_console_cd", "Open live Grid Telemetry Console")) }
                            .testTag("dev_open_grid_console_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.System.DebugConsole, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(viewerStringResource("dev_open_grid_console", "Open Grid Telemetry Console"))
                    }
                    ThemedButton(
                        onClick = { showRegionDebugConsoleSheet = true },
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("region_debug_console_open_cd", "Open Region Debug Console")) }
                            .testTag("dev_open_region_debug_console_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.System.DebugConsole, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(viewerStringResource("region_debug_console_open_btn", "Region Debug Console"))
                    }

                    val statusMsg = exportFeedback ?: lastExport
                    if (!statusMsg.isNullOrBlank()) {
                        ThemedInlineStatusBanner(
                            message = statusMsg,
                            tone = StatusBadgeTone.NEUTRAL,
                            icon = null,
                            textStyle = MaterialTheme.typography.labelMedium,
                            liveRegionAnnouncement = statusMsg,
                            modifier = Modifier.testTag("dev_settings_export_status"),
                        )
                    }
                }
            }

            item(key = "dev_settings_perf_hint_footer") {
                ThemedSurface(
                    containerColor = cs.surfaceContainerLowest,
                    border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant, width = 0.75.dp, enforceMinWidth = false),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier.padding(density.cardPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.PerformanceFps,
                            contentDescription = null,
                            tint = perfAccent,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = viewerStringResource("settings_developer_settings_tip_while_in_the_3d", "Tip: While in the 3D World view, you can close the Performance Monitor Overlay directly from its header or re-enable it anytime here."),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (showRegionDebugConsoleSheet) {
        FeatureSettingsHostBridge.host.RegionDebugConsoleHostSheet(
            host = host,
            onDismiss = { showRegionDebugConsoleSheet = false },
        )
    }
    if (showTextureConsoleSheet) {
        FeatureSettingsHostBridge.host.TextureConsoleHostSheet(
            host = host,
            onDismiss = { showTextureConsoleSheet = false },
        )
    }
}

fun renderMetadataStringPair(overlay: RenderMetadataOverlay): Pair<Int, Int> = when (overlay) {
    RenderMetadataOverlay.BOUNDING_BOXES ->
        ViewerResourceBridge.stringResByName("world_render_metadata_bounding_boxes_title", "Bounding Boxes") to ViewerResourceBridge.stringResByName("world_render_metadata_bounding_boxes_summary", "Draw 3D oriented bounding boxes around nearby objects")

    RenderMetadataOverlay.SURFACE_NORMALS ->
        ViewerResourceBridge.stringResByName("world_render_metadata_surface_normals_title", "Surface Normals") to ViewerResourceBridge.stringResByName("world_render_metadata_surface_normals_summary", "Draw surface normal needles on nearby prims and meshes")

    RenderMetadataOverlay.AVATAR_JOINTS ->
        ViewerResourceBridge.stringResByName("world_render_metadata_avatar_joints_title", "Avatar Joints") to ViewerResourceBridge.stringResByName("world_render_metadata_avatar_joints_summary", "Display bone hierarchies and joint pivots on nearby avatars")

    RenderMetadataOverlay.COLLISION_SKELETON ->
        ViewerResourceBridge.stringResByName("world_render_metadata_collision_skeleton_title", "Collision Skeleton") to ViewerResourceBridge.stringResByName("world_render_metadata_collision_skeleton_summary", "Visualize fitted-mesh collision volume boxes on nearby avatars")

    RenderMetadataOverlay.LIGHTS ->
        ViewerResourceBridge.stringResByName("world_render_metadata_lights_title", "Lights") to ViewerResourceBridge.stringResByName("world_render_metadata_lights_summary", "Show local point light falloff spheres and spotlight cones")

    RenderMetadataOverlay.REFLECTION_PROBES ->
        ViewerResourceBridge.stringResByName("world_render_metadata_reflection_probes_title", "Reflection Probes") to ViewerResourceBridge.stringResByName("world_render_metadata_reflection_probes_summary", "Show PBR reflection probe volumes and influence bounds")

    RenderMetadataOverlay.RAYCAST ->
        ViewerResourceBridge.stringResByName("world_render_metadata_raycast_title", "Raycast") to ViewerResourceBridge.stringResByName("world_render_metadata_raycast_summary", "Draw camera raycast probes and hit markers in 3D")

    RenderMetadataOverlay.LOD_INFO ->
        ViewerResourceBridge.stringResByName("world_render_metadata_lod_info_title", "LOD Info") to ViewerResourceBridge.stringResByName("world_render_metadata_lod_info_summary", "Project active LOD tier badges above nearby objects")

    RenderMetadataOverlay.TRIANGLE_COUNT ->
        ViewerResourceBridge.stringResByName("world_render_metadata_triangle_count_title", "Triangle Count") to ViewerResourceBridge.stringResByName("world_render_metadata_triangle_count_summary", "Project triangle count badges above nearby objects")

    RenderMetadataOverlay.TEXTURE_DENSITY ->
        ViewerResourceBridge.stringResByName("world_render_metadata_texture_density_title", "Texture Density") to ViewerResourceBridge.stringResByName("world_render_metadata_texture_density_summary", "Project estimated texel density (px/m) badges above nearby objects")
}
