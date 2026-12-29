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
import androidx.compose.ui.res.pluralStringResource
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.diagnostics.BugReportExporter
import app.linkpoint.viewer.diagnostics.BugReportSaveResult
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
internal fun DeveloperSettingsScreen(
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
                exportFeedback = ctx.getString(R.string.settings_dev_export_saved, res.locationLabel)
            }

            is BugReportSaveResult.Failed -> {
                exportFeedback = ctx.getString(R.string.settings_dev_export_failed, res.reason)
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
                    title = stringResource(R.string.shell_dev_overlays_logging_title),
                    subtitle = stringResource(R.string.shell_dev_overlays_logging_subtitle),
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
                                    R.string.settings_developer_badge_3d_hud_on
                                } else {
                                    R.string.settings_developer_badge_3d_hud_off
                                },
                            ),
                            accent = if (diagnosticHudEnabled) lp.ok else cs.outline,
                        )
                        SettingsAccentBadge(
                            text = stringResource(
                                if (fileLogExportEnabled) {
                                    R.string.settings_developer_badge_file_log_export_on
                                } else {
                                    R.string.settings_developer_badge_file_log_export_off
                                },
                            ),
                            accent = if (fileLogExportEnabled) lp.info else cs.outline,
                        )
                        SettingsAccentBadge(
                            text = stringResource(
                                if (perfMonitorEnabled) {
                                    R.string.settings_developer_badge_perf_overlay_on
                                } else {
                                    R.string.settings_developer_badge_perf_overlay_off
                                },
                            ),
                            accent = if (perfMonitorEnabled) cs.tertiary else cs.outline,
                        )
                        SettingsAccentBadge(
                            text = stringResource(
                                when (keypadModeOverride) {
                                    KeypadModeOverride.FORCE_OFF -> R.string.settings_developer_badge_keypad_forced_off

                                    KeypadModeOverride.FORCE_ON -> R.string.settings_developer_badge_keypad_preview_on

                                    KeypadModeOverride.AUTO -> if (keypadMode.hardwareDetected) {
                                        R.string.settings_developer_badge_keypad_hardware_on
                                    } else {
                                        R.string.settings_developer_badge_keypad_preview_off
                                    }
                                },
                            ),
                            accent = if (keypadMode.isKeypadActive) lp.ok else cs.outline,
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_developer_settings_changes_apply_immediately_across_the),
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
                            .semantics { contentDescription = ctx.getString(R.string.settings_dev_open_mcp_cd) }
                            .testTag("dev_settings_open_mcp_agent_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.System.AutomationBot, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(text = stringResource(R.string.more_mcp_agent_label))
                    }
                    ThemedButton(
                        onClick = onOpenDebugSettings,
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(R.string.debug_settings_open_cd) }
                            .testTag("dev_settings_open_debug_settings_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Action.BuildTools, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(text = stringResource(R.string.debug_settings_open_btn))
                    }
                }
            }

            item(key = "dev_settings_3d_hud_panel") {
                ThemedToolPanel(
                    title = stringResource(R.string.shell_dev_3d_hud_title),
                    subtitle = stringResource(
                        if (diagnosticHudEnabled) R.string.shell_dev_3d_hud_active_subtitle else R.string.shell_dev_3d_hud_hidden_subtitle,
                    ),
                    accentColor = diagAccent,
                    modifier = Modifier.testTag("dev_settings_3d_hud_panel"),
                ) {
                    ThemedSwitchRow(
                        title = stringResource(R.string.settings_dev_activate_3d_hud),
                        summary = stringResource(
                            if (diagnosticHudEnabled) R.string.shell_dev_3d_hud_enabled_summary else R.string.shell_dev_3d_hud_disabled_summary,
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
                        stringResource(R.string.world_always_run_state_on) to stringResource(R.string.world_always_run_state_off)
                    ThemedSwitchRow(
                        title = stringResource(R.string.settings_show_huds_in_mouselook_title),
                        summary = stringResource(R.string.settings_show_huds_in_mouselook_summary),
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
                    title = stringResource(R.string.shell_dev_keypad_mode_title),
                    subtitle = stringResource(
                        when (keypadModeOverride) {
                            KeypadModeOverride.FORCE_ON -> R.string.shell_dev_keypad_mode_active_subtitle

                            KeypadModeOverride.FORCE_OFF -> R.string.shell_dev_keypad_mode_forced_off_subtitle

                            KeypadModeOverride.AUTO -> if (keypadMode.hardwareDetected) {
                                R.string.shell_dev_keypad_mode_hardware_subtitle
                            } else {
                                R.string.shell_dev_keypad_mode_inactive_subtitle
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
                            text = stringResource(R.string.shell_dev_keypad_mode_switch_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurface,
                        )
                        Text(
                            text = stringResource(
                                when (keypadModeOverride) {
                                    KeypadModeOverride.FORCE_ON -> R.string.shell_dev_keypad_mode_enabled_summary

                                    KeypadModeOverride.FORCE_OFF -> R.string.shell_dev_keypad_mode_forced_off_summary

                                    KeypadModeOverride.AUTO -> if (keypadMode.hardwareDetected) {
                                        R.string.shell_dev_keypad_mode_hardware_summary
                                    } else {
                                        R.string.shell_dev_keypad_mode_disabled_summary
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
                                val labelRes = when (mode) {
                                    KeypadModeOverride.AUTO -> R.string.shell_dev_keypad_mode_option_auto
                                    KeypadModeOverride.FORCE_ON -> R.string.shell_dev_keypad_mode_option_force_on
                                    KeypadModeOverride.FORCE_OFF -> R.string.shell_dev_keypad_mode_option_force_off
                                }
                                ThemedChip(
                                    selected = keypadModeOverride == mode,
                                    onClick = { host.setKeypadModeOverride(mode) },
                                    label = { Text(stringResource(labelRes)) },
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
                    title = stringResource(R.string.world_beacons_highlights_section),
                    subtitle = stringResource(R.string.world_beacons_highlights_subtitle),
                    accentColor = diagAccent,
                    modifier = Modifier.testTag("dev_settings_beacons_panel"),
                ) {
                    ThemedSwitchRow(
                        title = stringResource(R.string.world_wireframe_mode_title),
                        summary = stringResource(R.string.world_wireframe_mode_summary),
                        checked = renderDebugFilter.showWireframe,
                        onCheckedChange = host::setShowWireframe,
                        modifier = Modifier.testTag("dev_settings_wireframe_mode_toggle"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.world_physics_shapes_title),
                        summary = stringResource(R.string.world_physics_shapes_summary),
                        checked = renderDebugFilter.showPhysicsShapes,
                        onCheckedChange = host::setShowPhysicsShapes,
                        modifier = Modifier.testTag("dev_settings_physics_shapes_toggle"),
                    )
                    if (renderDebugFilter.showPhysicsShapes) {
                        PhysicsShapesLegendRow(
                            modifier = Modifier.testTag("dev_settings_physics_legend"),
                        )
                        ThemedLabeledSlider(
                            label = stringResource(R.string.world_physics_range_label),
                            value = renderDebugFilter.physicsOverlayRangeMeters,
                            onValueChange = host::setPhysicsOverlayRangeMeters,
                            valueRange = RenderDebugFilter.MIN_PHYSICS_OVERLAY_RANGE_METERS..RenderDebugFilter.MAX_PHYSICS_OVERLAY_RANGE_METERS,
                            unit = SliderValueUnit.METERS,
                            valueFormatter = { "${it.roundToInt()} m" },
                            sliderModifier = Modifier.testTag("dev_settings_physics_range_slider"),
                        )
                        ThemedLabeledSlider(
                            label = stringResource(R.string.world_physics_opacity_label),
                            value = renderDebugFilter.physicsOverlayOpacity,
                            onValueChange = host::setPhysicsOverlayOpacity,
                            valueRange = RenderDebugFilter.MIN_PHYSICS_OVERLAY_OPACITY..RenderDebugFilter.MAX_PHYSICS_OVERLAY_OPACITY,
                            unit = SliderValueUnit.PERCENT,
                            valueFormatter = { "${(it * 100f).roundToInt()}%" },
                            sliderModifier = Modifier.testTag("dev_settings_physics_opacity_slider"),
                        )
                    }
                    ThemedSwitchRow(
                        title = stringResource(R.string.world_highlight_transparent_title),
                        summary = stringResource(R.string.world_highlight_transparent_summary),
                        checked = renderDebugFilter.highlightTransparent,
                        onCheckedChange = host::setHighlightTransparent,
                        modifier = Modifier.testTag("dev_settings_highlight_transparent_toggle"),
                    )
                    val categoryRows = listOf(
                        BeaconCategory.SCRIPTED to R.string.world_beacon_scripted_title,
                        BeaconCategory.TOUCH_SCRIPTED to R.string.world_beacon_touch_scripted_title,
                        BeaconCategory.PHYSICAL to R.string.world_beacon_physical_title,
                        BeaconCategory.SOUND to R.string.world_beacon_sound_title,
                        BeaconCategory.PARTICLE to R.string.world_beacon_particle_title,
                        BeaconCategory.MEDIA to R.string.world_beacon_media_title,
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
                        label = stringResource(R.string.world_beacon_range_label),
                        value = renderDebugFilter.beaconRangeMeters,
                        onValueChange = host::setBeaconRangeMeters,
                        valueRange = RenderDebugFilter.MIN_BEACON_RANGE_METERS..RenderDebugFilter.MAX_BEACON_RANGE_METERS,
                        unit = SliderValueUnit.METERS,
                        valueFormatter = { "${it.roundToInt()} m" },
                        sliderModifier = Modifier.testTag("dev_settings_beacon_range_slider"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(R.string.world_beacon_width_label),
                        value = renderDebugFilter.beaconWidthMeters,
                        onValueChange = host::setBeaconWidthMeters,
                        valueRange = RenderDebugFilter.MIN_BEACON_WIDTH_METERS..RenderDebugFilter.MAX_BEACON_WIDTH_METERS,
                        unit = SliderValueUnit.METERS,
                        valueFormatter = { "${(it * 100f).roundToInt()} cm" },
                        sliderModifier = Modifier.testTag("dev_settings_beacon_width_slider"),
                    )
                    if (renderDebugFilter.hasActiveDiagnosticOverlays) {
                        val clearOverlaysCd = stringResource(R.string.world_clear_overlays_cd)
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
                            Text(text = stringResource(R.string.world_clear_overlays_chip))
                        }
                    }
                }
            }

            item(key = "dev_settings_render_metadata_panel") {
                ThemedToolPanel(
                    title = stringResource(R.string.world_render_metadata_section_title),
                    subtitle = stringResource(R.string.world_render_metadata_section_subtitle),
                    accentColor = diagAccent,
                    modifier = Modifier.testTag("dev_settings_render_metadata_panel"),
                ) {
                    val groupedOverlays = listOf(
                        RenderMetadataOverlayGroup.GEOMETRY to R.string.world_render_metadata_group_geometry,
                        RenderMetadataOverlayGroup.AVATAR_RIGGING to R.string.world_render_metadata_group_avatar_rigging,
                        RenderMetadataOverlayGroup.LIGHTING_AND_PROBES to R.string.world_render_metadata_group_lighting_probes,
                        RenderMetadataOverlayGroup.PERFORMANCE_AND_TEXTURES to R.string.world_render_metadata_group_performance_textures,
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
                        label = stringResource(R.string.world_render_metadata_range_label),
                        value = renderDebugFilter.renderMetadataRangeMeters,
                        onValueChange = host::setRenderMetadataRangeMeters,
                        valueRange = RenderDebugFilter.MIN_RENDER_METADATA_RANGE_METERS..RenderDebugFilter.MAX_RENDER_METADATA_RANGE_METERS,
                        unit = SliderValueUnit.METERS,
                        valueFormatter = { "${it.roundToInt()} m" },
                        sliderModifier = Modifier.testTag("dev_settings_render_metadata_range_slider"),
                    )
                    if (renderDebugFilter.hasActiveRenderMetadataOverlays) {
                        val clearOverlaysCd = stringResource(R.string.world_clear_overlays_cd)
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
                            Text(text = stringResource(R.string.world_clear_overlays_chip))
                        }
                    }
                }
            }

            item(key = "dev_settings_perf_panel") {
                ThemedToolPanel(
                    title = stringResource(R.string.shell_dev_perf_overlay_title),
                    subtitle = stringResource(
                        if (perfMonitorEnabled) R.string.shell_dev_perf_overlay_enabled_subtitle else R.string.shell_dev_perf_overlay_disabled_subtitle,
                    ),
                    accentColor = perfAccent,
                    modifier = Modifier.testTag("dev_settings_perf_panel"),
                ) {
                    ThemedSwitchRow(
                        title = stringResource(R.string.settings_dev_activate_perf_overlay),
                        summary = stringResource(
                            if (perfMonitorEnabled) R.string.shell_dev_perf_overlay_enabled_summary else R.string.shell_dev_perf_overlay_disabled_summary,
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
                                text = stringResource(R.string.settings_developer_settings_configured_render_profile),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.settings_developer_settings_v_sync_draw_m_objs, vsyncMode.label, drawDistanceMeters.toInt(), maxDrawnObjects, vramBudgetMb),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                                color = cs.onSurfaceVariant,
                            )
                            val onLabel = stringResource(R.string.world_always_run_state_on)
                            val offLabel = stringResource(R.string.settings_cellular_data_saver_mode_off)
                            Text(
                                text = stringResource(
                                    R.string.settings_developer_settings_dynres_eco_preload_queued_ready,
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
                            .semantics { contentDescription = ctx.getString(R.string.texture_console_open_cd) }
                            .testTag("dev_open_texture_console_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Inventory.Texture, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(stringResource(R.string.texture_console_open_btn))
                    }
                }
            }

            item(key = "dev_settings_file_log_panel") {
                val exportModeLabel = stringResource(
                    if (fileLogExportEnabled) R.string.shell_dev_auto_export_on else R.string.shell_dev_manual_export,
                )
                ThemedToolPanel(
                    title = stringResource(R.string.shell_dev_file_log_export_title),
                    subtitle = pluralStringResource(R.plurals.shell_dev_file_log_export_subtitle, reports.size, reports.size, exportModeLabel),
                    accentColor = exportAccent,
                    modifier = Modifier.testTag("dev_settings_file_log_panel"),
                ) {
                    ThemedSwitchRow(
                        title = stringResource(R.string.settings_dev_activate_file_log_export),
                        summary = if (fileLogExportEnabled) {
                            stringResource(R.string.shell_dev_file_log_enabled_summary, BugReportExporter.DOWNLOADS_SUBFOLDER)
                        } else {
                            stringResource(R.string.shell_dev_file_log_disabled_summary)
                        },
                        checked = fileLogExportEnabled,
                        onCheckedChange = { host.bugReporter.setAutoSaveToDownloadsEnabled(it) },
                        modifier = Modifier.testTag("dev_settings_file_log_export_toggle"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.settings_dev_auto_crash_capture),
                        summary = stringResource(
                            if (autoCaptureEnabled) R.string.shell_dev_auto_capture_enabled_summary else R.string.shell_dev_auto_capture_disabled_summary,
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
                            .semantics { contentDescription = ctx.getString(R.string.settings_dev_export_session_log_cd) }
                            .testTag("dev_settings_export_session_log_button"),
                        variant = ThemedButtonVariant.TONAL,
                    ) {
                        Icon(LinkpointIcons.Inventory.Notecard, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(stringResource(R.string.settings_developer_settings_export_session_telemetry_log_to))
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
                            .semantics { contentDescription = ctx.getString(R.string.settings_dev_export_bug_reports_cd) }
                            .testTag("dev_settings_export_all_reports_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Action.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(stringResource(R.string.settings_developer_settings_export_all_bug_reports_to, reports.size))
                    }
                    ThemedButton(
                        onClick = onOpenBugReports,
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(R.string.settings_dev_open_bug_reports_cd) }
                            .testTag("dev_settings_open_bug_reports_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.System.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(stringResource(R.string.settings_developer_settings_open_full_bug_reports_filamat))
                    }
                    ThemedButton(
                        onClick = onOpenOfflineGrid,
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(R.string.settings_dev_open_offline_grid_cd) }
                            .testTag("dev_open_offline_grid_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.System.Database, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(stringResource(R.string.dev_open_offline_grid))
                    }
                    ThemedButton(
                        onClick = onOpenGridConsole,
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(R.string.settings_dev_open_telemetry_console_cd) }
                            .testTag("dev_open_grid_console_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.System.DebugConsole, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(stringResource(R.string.dev_open_grid_console))
                    }
                    ThemedButton(
                        onClick = { showRegionDebugConsoleSheet = true },
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(R.string.region_debug_console_open_cd) }
                            .testTag("dev_open_region_debug_console_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.System.DebugConsole, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(stringResource(R.string.region_debug_console_open_btn))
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
                            text = stringResource(R.string.settings_developer_settings_tip_while_in_the_3d),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (showRegionDebugConsoleSheet) {
        RegionDebugConsoleHostSheet(
            host = host,
            onDismiss = { showRegionDebugConsoleSheet = false },
        )
    }
    if (showTextureConsoleSheet) {
        TextureConsoleHostSheet(
            host = host,
            onDismiss = { showTextureConsoleSheet = false },
        )
    }
}

internal fun renderMetadataStringPair(overlay: RenderMetadataOverlay): Pair<Int, Int> = when (overlay) {
    RenderMetadataOverlay.BOUNDING_BOXES ->
        R.string.world_render_metadata_bounding_boxes_title to R.string.world_render_metadata_bounding_boxes_summary

    RenderMetadataOverlay.SURFACE_NORMALS ->
        R.string.world_render_metadata_surface_normals_title to R.string.world_render_metadata_surface_normals_summary

    RenderMetadataOverlay.AVATAR_JOINTS ->
        R.string.world_render_metadata_avatar_joints_title to R.string.world_render_metadata_avatar_joints_summary

    RenderMetadataOverlay.COLLISION_SKELETON ->
        R.string.world_render_metadata_collision_skeleton_title to R.string.world_render_metadata_collision_skeleton_summary

    RenderMetadataOverlay.LIGHTS ->
        R.string.world_render_metadata_lights_title to R.string.world_render_metadata_lights_summary

    RenderMetadataOverlay.REFLECTION_PROBES ->
        R.string.world_render_metadata_reflection_probes_title to R.string.world_render_metadata_reflection_probes_summary

    RenderMetadataOverlay.RAYCAST ->
        R.string.world_render_metadata_raycast_title to R.string.world_render_metadata_raycast_summary

    RenderMetadataOverlay.LOD_INFO ->
        R.string.world_render_metadata_lod_info_title to R.string.world_render_metadata_lod_info_summary

    RenderMetadataOverlay.TRIANGLE_COUNT ->
        R.string.world_render_metadata_triangle_count_title to R.string.world_render_metadata_triangle_count_summary

    RenderMetadataOverlay.TEXTURE_DENSITY ->
        R.string.world_render_metadata_texture_density_title to R.string.world_render_metadata_texture_density_summary
}
