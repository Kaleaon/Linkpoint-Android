package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dGridDensity
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudClusterVisibilitySettings
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudOverlayPaddingPreset
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.HudToolbarLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

private const val SCALE_STEP = 0.05f
private const val PADDING_STEP = 0.02f
private const val SCALE_SLIDER_STEPS = 24 // 0.50..1.75 in 0.05 (5%) increments
private const val CLUSTER_SCALE_SLIDER_STEPS = 12 // 0.75..1.40 in 0.05 (5%) increments
private const val PADDING_SLIDER_STEPS = 14 // 0.00..0.30 in 0.02 (2%) increments

/**
 * Reusable global 3D HUD scaling slider, per-cluster 2D HUD scale sliders, edge-padding preset
 * chips, per-edge padding sliders, and live viewport schematic preview hosted in Settings.
 */
@Composable
fun HudOverlayLayoutControls(
    settings: HudOverlayLayoutSettings,
    onGlobalScaleChange: (Float) -> Unit,
    onHorizontalPaddingChange: (Float) -> Unit,
    onTopPaddingChange: (Float) -> Unit,
    onBottomPaddingChange: (Float) -> Unit,
    onSelectPreset: (HudOverlayPaddingPreset) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    onOneHandedModeChange: (OneHandedHudMode) -> Unit = {},
    onGridDensityChange: (Hud2dGridDensity) -> Unit = {},
    onSnapToGridChange: (Boolean) -> Unit = {},
    onEdit2dLayout: (() -> Unit)? = null,
    onCustomizeToolbarButtons: (() -> Unit)? = null,
    onTopEssentialsScaleChange: (Float) -> Unit = {},
    onMovementPadScaleChange: (Float) -> Unit = {},
    onActionClusterScaleChange: (Float) -> Unit = {},
    onChatBarScaleChange: (Float) -> Unit = {},
    onMinimapScaleChange: (Float) -> Unit = {},
    onPerfOverlayScaleChange: (Float) -> Unit = {},
    onDesktopCameraHudScaleChange: (Float) -> Unit = {},
    onMacroStripScaleChange: (Float) -> Unit = {},
    onVoiceCaptionsScaleChange: (Float) -> Unit = {},
    onHopItineraryScaleChange: (Float) -> Unit = {},
    onSoundRadarScaleChange: (Float) -> Unit = {},
    onSideToolbarScaleChange: (Float) -> Unit = {},
    tagPrefix: String = "hud_layout",
    showSummary: Boolean = false,
    visibility: HudClusterVisibilitySettings? = null,
    toolbarLayout: HudToolbarLayoutSettings = HudToolbarLayoutSettings.DEFAULT,
    thumbstickPlacement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
    previewOrientation: Hud2dLayoutOrientation = currentLinkpointWindowClass().let { windowClass ->
        Hud2dLayoutOrientation.fromViewport(
            viewportWidthDp = windowClass.widthDp,
            viewportHeightDp = windowClass.heightDp,
        )
    },
    onPreviewOrientationChange: ((Hud2dLayoutOrientation) -> Unit)? = null,
    onTopEssentialsBarVisibleChange: ((Boolean) -> Unit)? = null,
    onMovementPadVisibleChange: ((Boolean) -> Unit)? = null,
    onActionClusterVisibleChange: ((Boolean) -> Unit)? = null,
    onBottomChatBarVisibleChange: ((Boolean) -> Unit)? = null,
    onMiniMapVisibleChange: ((Boolean) -> Unit)? = null,
    onPerformanceOverlaysVisibleChange: ((Boolean) -> Unit)? = null,
    onInlineCamGfxOverlayVisibleChange: ((Boolean) -> Unit)? = null,
    onDesktopCameraHudVisibleChange: ((Boolean) -> Unit)? = null,
    onMacroStripVisibleChange: ((Boolean) -> Unit)? = null,
    onVoiceCaptionsVisibleChange: ((Boolean) -> Unit)? = null,
    onHopItineraryVisibleChange: ((Boolean) -> Unit)? = null,
    onSoundRadarVisibleChange: ((Boolean) -> Unit)? = null,
    onShowAllClusters: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val windowClass = currentLinkpointWindowClass()
    val normalized = settings.normalized()
    val activePreset = normalized.matchingPreset()
    val disclosure = rememberSettingsSubSectionDisclosureState()
    var internalPreviewOrientation by remember(previewOrientation) { mutableStateOf(previewOrientation) }
    val effectivePreviewOrientation = if (onPreviewOrientationChange != null) {
        previewOrientation
    } else {
        internalPreviewOrientation
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_controls"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        if (showSummary) {
            Text(
                text = stringResource(FeatureSettingsR.string.hud_layout_panel_summary),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }

        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            for (orientation in Hud2dLayoutOrientation.entries) {
                ThemedChip(
                    selected = effectivePreviewOrientation == orientation,
                    onClick = {
                        if (onPreviewOrientationChange != null) {
                            onPreviewOrientationChange(orientation)
                        } else {
                            internalPreviewOrientation = orientation
                        }
                    },
                    label = { Text(hud2dOrientationLabel(orientation)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_preview_orientation_${orientation.key}"),
                )
            }
        }

        HudOverlayLayoutPreview(
            settings = normalized,
            visibility = visibility,
            toolbarLayout = toolbarLayout,
            thumbstickPlacement = thumbstickPlacement,
            previewOrientation = effectivePreviewOrientation,
            viewportWidthDp = windowClass.widthDp,
            viewportHeightDp = windowClass.heightDp,
            modifier = Modifier.testTag("${tagPrefix}_preview"),
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = viewerStringResource("hud_layout_one_handed_label", "One-Handed Thumb Arc"),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = cs.onSurface,
            )
            Text(
                text = stringResource(FeatureSettingsR.string.hud_layout_one_handed_summary),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (mode in OneHandedHudMode.entries) {
                    ThemedChip(
                        selected = normalized.oneHandedMode == mode,
                        onClick = { onOneHandedModeChange(mode) },
                        label = { Text(stringResource(oneHandedModeLabelRes(mode))) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${tagPrefix}_one_handed_${mode.key}"),
                    )
                }
            }
            if (normalized.oneHandedMode.isActive && normalized.clusterPositionsFor(Hud2dLayoutOrientation.PORTRAIT).isNotEmpty()) {
                Text(
                    text = viewerStringResource("hud_layout_one_handed_custom_positions_paused", "Saved portrait custom positions are paused while one-handed mode is active and restore when turned off."),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.secondary,
                    modifier = Modifier.testTag("${tagPrefix}_one_handed_custom_positions_notice"),
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = viewerStringResource("hud_layout_grid_section_label", "2D HUD Snap Grid"),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = cs.onSurface,
            )
            ThemedSwitchRow(
                title = viewerStringResource("hud_layout_snap_to_grid_title", "Snap to Grid"),
                summary = viewerStringResource(
                    "hud_layout_snap_to_grid_summary",
                    "Align dragged 2D HUD clusters to grid intersections; turn off for freeform placement",
                ),
                checked = normalized.snapToGrid,
                onCheckedChange = onSnapToGridChange,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("${tagPrefix}_snap_to_grid_toggle"),
            )
            Text(
                text = viewerStringResource("hud_layout_grid_density_label", "Grid Density"),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = cs.onSurfaceVariant,
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (densityPreset in Hud2dGridDensity.entries) {
                    val presetLabel = hud2dGridDensityPresetLabel(densityPreset)
                    val presetCd = viewerStringResource(
                        "hud_layout_grid_density_cd",
                        "Grid density %1\$d by %2\$d",
                        densityPreset.columns,
                        densityPreset.rows,
                    )
                    ThemedChip(
                        selected = normalized.gridDensity == densityPreset,
                        onClick = { onGridDensityChange(densityPreset) },
                        label = { Text(presetLabel) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = presetCd }
                            .testTag("${tagPrefix}_grid_density_${densityPreset.key}"),
                    )
                }
            }
        }

        AdaptiveCompactEntityHeader(
            title = {
                Text(
                    text = stringResource(FeatureSettingsR.string.hud_layout_padding_presets_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                )
            },
            trailing =
            if (activePreset == null) {
                {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = cs.secondaryContainer,
                        contentColor = cs.onSecondaryContainer,
                        modifier = Modifier.testTag("${tagPrefix}_padding_custom_badge"),
                    ) {
                        Text(
                            text = stringResource(FeatureSettingsR.string.hud_layout_padding_custom_badge),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
                        )
                    }
                }
            } else {
                null
            },
        )

        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            for (preset in HudOverlayPaddingPreset.entries) {
                ThemedChip(
                    selected = activePreset == preset,
                    onClick = { onSelectPreset(preset) },
                    label = { Text(stringResource(presetLabelRes(preset))) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_preset_${preset.key}"),
                )
            }
        }

        val scaleAndPaddingOverrides = (if (normalized.globalScalePercent != 100) 1 else 0) +
            (if (normalized.horizontalPaddingPercent != 0) 1 else 0) +
            (if (normalized.topPaddingPercent != 0) 1 else 0) +
            (if (normalized.bottomPaddingPercent != 0) 1 else 0)
        ThemedAccordionSection(
            title = stringResource(FeatureSettingsR.string.hud_layout_global_scale_label),
            expanded = disclosure.isExpanded(SettingsSubSectionIds.HUD_SCALE_AND_PADDING),
            onToggle = { disclosure.toggle(SettingsSubSectionIds.HUD_SCALE_AND_PADDING) },
            activeCount = scaleAndPaddingOverrides,
            hasActiveOverride = scaleAndPaddingOverrides > 0,
            modifier = Modifier.testTag("${tagPrefix}_accordion_scale_padding"),
        ) {
            ThemedLabeledSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_global_scale_label),
                summary = stringResource(FeatureSettingsR.string.hud_layout_global_scale_summary),
                value = normalized.globalScale,
                onValueChange = { raw ->
                    val snapped = ((raw / SCALE_STEP).roundToInt() * SCALE_STEP)
                        .coerceIn(HudOverlayLayoutSettings.MIN_GLOBAL_SCALE, HudOverlayLayoutSettings.MAX_GLOBAL_SCALE)
                    onGlobalScaleChange(snapped)
                },
                valueRange = HudOverlayLayoutSettings.MIN_GLOBAL_SCALE..HudOverlayLayoutSettings.MAX_GLOBAL_SCALE,
                steps = SCALE_SLIDER_STEPS,
                unit = SliderValueUnit.PERCENT,
                valueFormatter = { "${(it * 100f).roundToInt()}%" },
                sliderModifier = Modifier.testTag("${tagPrefix}_global_scale_slider"),
            )

            ThemedLabeledSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_padding_horizontal_label),
                value = normalized.horizontalPadding,
                onValueChange = { raw ->
                    val snapped = ((raw / PADDING_STEP).roundToInt() * PADDING_STEP)
                        .coerceIn(0f, HudOverlayLayoutSettings.MAX_PADDING)
                    onHorizontalPaddingChange(snapped)
                },
                valueRange = 0f..HudOverlayLayoutSettings.MAX_PADDING,
                steps = PADDING_SLIDER_STEPS,
                unit = SliderValueUnit.PERCENT,
                valueFormatter = { "${(it * 100f).roundToInt()}%" },
                sliderModifier = Modifier.testTag("${tagPrefix}_padding_horizontal_slider"),
            )

            ThemedLabeledSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_padding_top_label),
                value = normalized.topPadding,
                onValueChange = { raw ->
                    val snapped = ((raw / PADDING_STEP).roundToInt() * PADDING_STEP)
                        .coerceIn(0f, HudOverlayLayoutSettings.MAX_PADDING)
                    onTopPaddingChange(snapped)
                },
                valueRange = 0f..HudOverlayLayoutSettings.MAX_PADDING,
                steps = PADDING_SLIDER_STEPS,
                unit = SliderValueUnit.PERCENT,
                valueFormatter = { "${(it * 100f).roundToInt()}%" },
                sliderModifier = Modifier.testTag("${tagPrefix}_padding_top_slider"),
            )

            ThemedLabeledSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_padding_bottom_label),
                value = normalized.bottomPadding,
                onValueChange = { raw ->
                    val snapped = ((raw / PADDING_STEP).roundToInt() * PADDING_STEP)
                        .coerceIn(0f, HudOverlayLayoutSettings.MAX_PADDING)
                    onBottomPaddingChange(snapped)
                },
                valueRange = 0f..HudOverlayLayoutSettings.MAX_PADDING,
                steps = PADDING_SLIDER_STEPS,
                unit = SliderValueUnit.PERCENT,
                valueFormatter = { "${(it * 100f).roundToInt()}%" },
                sliderModifier = Modifier.testTag("${tagPrefix}_padding_bottom_slider"),
            )
        }

        val clusterScaleOverrides = listOf(
            normalized.topEssentialsScale,
            normalized.movementPadScale,
            normalized.actionClusterScale,
            normalized.chatBarScale,
            normalized.minimapScale,
            normalized.perfOverlayScale,
            normalized.desktopCameraHudScale,
            normalized.macroStripScale,
            normalized.voiceCaptionsScale,
            normalized.hopItineraryScale,
            normalized.soundRadarScale,
            normalized.sideToolbarScale,
        ).count { (it * 100f).roundToInt() != 100 }
        ThemedAccordionSection(
            title = stringResource(FeatureSettingsR.string.hud_layout_cluster_scales_label),
            expanded = disclosure.isExpanded(SettingsSubSectionIds.HUD_CLUSTER_SCALES),
            onToggle = { disclosure.toggle(SettingsSubSectionIds.HUD_CLUSTER_SCALES) },
            activeCount = clusterScaleOverrides,
            hasActiveOverride = clusterScaleOverrides > 0,
            modifier = Modifier.testTag("${tagPrefix}_accordion_cluster_scales"),
        ) {
            ClusterScaleSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_cluster_top_essentials_label),
                value = normalized.topEssentialsScale,
                onValueChange = onTopEssentialsScaleChange,
                testTag = "${tagPrefix}_top_essentials_scale_slider",
            )
            ClusterScaleSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_cluster_movement_pad_label),
                value = normalized.movementPadScale,
                onValueChange = onMovementPadScaleChange,
                testTag = "${tagPrefix}_movement_pad_scale_slider",
            )
            ClusterScaleSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_cluster_action_cluster_label),
                value = normalized.actionClusterScale,
                onValueChange = onActionClusterScaleChange,
                testTag = "${tagPrefix}_action_cluster_scale_slider",
            )
            ClusterScaleSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_cluster_chat_bar_label),
                value = normalized.chatBarScale,
                onValueChange = onChatBarScaleChange,
                testTag = "${tagPrefix}_chat_bar_scale_slider",
            )
            ClusterScaleSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_cluster_minimap_label),
                value = normalized.minimapScale,
                onValueChange = onMinimapScaleChange,
                testTag = "${tagPrefix}_minimap_scale_slider",
            )
            ClusterScaleSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_cluster_perf_overlay_label),
                value = normalized.perfOverlayScale,
                onValueChange = onPerfOverlayScaleChange,
                testTag = "${tagPrefix}_perf_overlay_scale_slider",
            )
            ClusterScaleSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_cluster_desktop_camera_hud_label),
                value = normalized.desktopCameraHudScale,
                onValueChange = onDesktopCameraHudScaleChange,
                testTag = "${tagPrefix}_desktop_camera_hud_scale_slider",
            )
            ClusterScaleSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_cluster_macro_strip_label),
                value = normalized.macroStripScale,
                onValueChange = onMacroStripScaleChange,
                testTag = "${tagPrefix}_macro_strip_scale_slider",
            )
            ClusterScaleSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_cluster_voice_captions_label),
                value = normalized.voiceCaptionsScale,
                onValueChange = onVoiceCaptionsScaleChange,
                testTag = "${tagPrefix}_voice_captions_scale_slider",
            )
            ClusterScaleSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_cluster_hop_itinerary_label),
                value = normalized.hopItineraryScale,
                onValueChange = onHopItineraryScaleChange,
                testTag = "${tagPrefix}_hop_itinerary_scale_slider",
            )
            ClusterScaleSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_cluster_sound_radar_label),
                value = normalized.soundRadarScale,
                onValueChange = onSoundRadarScaleChange,
                testTag = "${tagPrefix}_sound_radar_scale_slider",
            )
            ClusterScaleSlider(
                label = stringResource(FeatureSettingsR.string.hud_layout_cluster_side_toolbar_label),
                value = normalized.sideToolbarScale,
                onValueChange = onSideToolbarScaleChange,
                testTag = "${tagPrefix}_side_toolbar_scale_slider",
            )
        }

        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
        ) {
            if (onCustomizeToolbarButtons != null) {
                HudToolbarCustomizeButton(onClick = onCustomizeToolbarButtons, tagPrefix = tagPrefix)
            }
            if (onEdit2dLayout != null) {
                ThemedButton(
                    onClick = onEdit2dLayout,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("${tagPrefix}_edit_2d_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.TilesGrid,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(viewerStringResource("hud_layout_edit_2d_button", "Edit 2D HUD Layout"))
                }
            }
            ThemedButton(
                onClick = onReset,
                enabled = !normalized.isDefault,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("${tagPrefix}_reset_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Restart,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(viewerStringResource("hud_layout_reset_button", "Reset All Scales, Padding & Positions"))
            }
        }

        if (
            visibility != null &&
            onTopEssentialsBarVisibleChange != null &&
            onMovementPadVisibleChange != null &&
            onActionClusterVisibleChange != null &&
            onBottomChatBarVisibleChange != null &&
            onMiniMapVisibleChange != null &&
            onPerformanceOverlaysVisibleChange != null &&
            onShowAllClusters != null
        ) {
            ThemedHorizontalDivider()
            HudClusterVisibilityControls(
                visibility = visibility,
                disclosure = disclosure,
                onTopEssentialsBarVisibleChange = onTopEssentialsBarVisibleChange,
                onMovementPadVisibleChange = onMovementPadVisibleChange,
                onActionClusterVisibleChange = onActionClusterVisibleChange,
                onBottomChatBarVisibleChange = onBottomChatBarVisibleChange,
                onMiniMapVisibleChange = onMiniMapVisibleChange,
                onPerformanceOverlaysVisibleChange = onPerformanceOverlaysVisibleChange,
                onInlineCamGfxOverlayVisibleChange = onInlineCamGfxOverlayVisibleChange,
                onDesktopCameraHudVisibleChange = onDesktopCameraHudVisibleChange,
                onMacroStripVisibleChange = onMacroStripVisibleChange,
                onVoiceCaptionsVisibleChange = onVoiceCaptionsVisibleChange,
                onHopItineraryVisibleChange = onHopItineraryVisibleChange,
                onSoundRadarVisibleChange = onSoundRadarVisibleChange,
                onShowAllClusters = onShowAllClusters,
                tagPrefix = tagPrefix,
            )
        }
    }
}

@Composable
private fun HudClusterVisibilityControls(
    visibility: HudClusterVisibilitySettings,
    disclosure: SettingsSubSectionDisclosureState,
    onTopEssentialsBarVisibleChange: (Boolean) -> Unit,
    onMovementPadVisibleChange: (Boolean) -> Unit,
    onActionClusterVisibleChange: (Boolean) -> Unit,
    onBottomChatBarVisibleChange: (Boolean) -> Unit,
    onMiniMapVisibleChange: (Boolean) -> Unit,
    onPerformanceOverlaysVisibleChange: (Boolean) -> Unit,
    onShowAllClusters: () -> Unit,
    tagPrefix: String,
    onInlineCamGfxOverlayVisibleChange: ((Boolean) -> Unit)? = null,
    onDesktopCameraHudVisibleChange: ((Boolean) -> Unit)? = null,
    onMacroStripVisibleChange: ((Boolean) -> Unit)? = null,
    onVoiceCaptionsVisibleChange: ((Boolean) -> Unit)? = null,
    onHopItineraryVisibleChange: ((Boolean) -> Unit)? = null,
    onSoundRadarVisibleChange: ((Boolean) -> Unit)? = null,
) {
    val defaultVisibility = HudClusterVisibilitySettings()
    val visibilityOverrideCount = (if (visibility.showTopEssentialsBar != defaultVisibility.showTopEssentialsBar) 1 else 0) +
        (if (visibility.showMovementPad != defaultVisibility.showMovementPad) 1 else 0) +
        (if (visibility.showActionCluster != defaultVisibility.showActionCluster) 1 else 0) +
        (if (visibility.showBottomChatBar != defaultVisibility.showBottomChatBar) 1 else 0) +
        (if (visibility.showMiniMap != defaultVisibility.showMiniMap) 1 else 0) +
        (if (visibility.showPerformanceOverlays != defaultVisibility.showPerformanceOverlays) 1 else 0) +
        (if (onInlineCamGfxOverlayVisibleChange != null && visibility.showInlineCamGfxOverlay != defaultVisibility.showInlineCamGfxOverlay) 1 else 0) +
        (if (onDesktopCameraHudVisibleChange != null && visibility.showDesktopCameraHud != defaultVisibility.showDesktopCameraHud) 1 else 0) +
        (if (onMacroStripVisibleChange != null && visibility.showMacroStrip != defaultVisibility.showMacroStrip) 1 else 0) +
        (if (onVoiceCaptionsVisibleChange != null && visibility.showVoiceCaptions != defaultVisibility.showVoiceCaptions) 1 else 0) +
        (if (onHopItineraryVisibleChange != null && visibility.showHopItinerary != defaultVisibility.showHopItinerary) 1 else 0) +
        (if (onSoundRadarVisibleChange != null && visibility.showSoundRadar != defaultVisibility.showSoundRadar) 1 else 0)

    ThemedAccordionSection(
        title = stringResource(FeatureSettingsR.string.hud_visibility_section_title),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.HUD_CLUSTER_VISIBILITY),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.HUD_CLUSTER_VISIBILITY) },
        activeCount = visibilityOverrideCount,
        hasActiveOverride = visibilityOverrideCount > 0,
        modifier = Modifier.testTag("${tagPrefix}_visibility_section"),
    ) {
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.hud_visibility_top_bar_title),
            summary = stringResource(FeatureSettingsR.string.hud_visibility_top_bar_summary),
            checked = visibility.showTopEssentialsBar,
            onCheckedChange = onTopEssentialsBarVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_top_bar"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.hud_visibility_movement_pad_title),
            summary = stringResource(FeatureSettingsR.string.hud_visibility_movement_pad_summary),
            checked = visibility.showMovementPad,
            onCheckedChange = onMovementPadVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_movement_pad"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.hud_visibility_action_cluster_title),
            summary = stringResource(FeatureSettingsR.string.hud_visibility_action_cluster_summary),
            checked = visibility.showActionCluster,
            onCheckedChange = onActionClusterVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_action_cluster"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.hud_visibility_bottom_chat_bar_title),
            summary = stringResource(FeatureSettingsR.string.hud_visibility_bottom_chat_bar_summary),
            checked = visibility.showBottomChatBar,
            onCheckedChange = onBottomChatBarVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_bottom_chat_bar"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.hud_visibility_minimap_title),
            summary = stringResource(FeatureSettingsR.string.hud_visibility_minimap_summary),
            checked = visibility.showMiniMap,
            onCheckedChange = onMiniMapVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_minimap"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.hud_visibility_performance_title),
            summary = stringResource(FeatureSettingsR.string.hud_visibility_performance_summary),
            checked = visibility.showPerformanceOverlays,
            onCheckedChange = onPerformanceOverlaysVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_performance"),
        )
        if (onInlineCamGfxOverlayVisibleChange != null) {
            ThemedSwitchRow(
                title = viewerStringResource("hud_visibility_inline_cam_gfx_title", "Inline CAM / GFX Strip"),
                summary = viewerStringResource("hud_visibility_inline_cam_gfx_summary", "Quick camera preset and graphics readout strip"),
                checked = visibility.showInlineCamGfxOverlay,
                onCheckedChange = onInlineCamGfxOverlayVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_inline_cam_gfx"),
            )
        }
        if (onDesktopCameraHudVisibleChange != null) {
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.hud_visibility_desktop_camera_hud_title),
                summary = stringResource(FeatureSettingsR.string.hud_visibility_desktop_camera_hud_summary),
                checked = visibility.showDesktopCameraHud,
                onCheckedChange = onDesktopCameraHudVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_desktop_camera_hud"),
            )
        }
        if (onMacroStripVisibleChange != null) {
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.hud_visibility_macro_strip_title),
                summary = stringResource(FeatureSettingsR.string.hud_visibility_macro_strip_summary),
                checked = visibility.showMacroStrip,
                onCheckedChange = onMacroStripVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_macro_strip"),
            )
        }
        if (onVoiceCaptionsVisibleChange != null) {
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.hud_visibility_voice_captions_title),
                summary = stringResource(FeatureSettingsR.string.hud_visibility_voice_captions_summary),
                checked = visibility.showVoiceCaptions,
                onCheckedChange = onVoiceCaptionsVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_voice_captions"),
            )
        }
        if (onHopItineraryVisibleChange != null) {
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.hud_visibility_hop_itinerary_title),
                summary = stringResource(FeatureSettingsR.string.hud_visibility_hop_itinerary_summary),
                checked = visibility.showHopItinerary,
                onCheckedChange = onHopItineraryVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_hop_itinerary"),
            )
        }
        if (onSoundRadarVisibleChange != null) {
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.hud_visibility_sound_radar_title),
                summary = stringResource(FeatureSettingsR.string.hud_visibility_sound_radar_summary),
                checked = visibility.showSoundRadar,
                onCheckedChange = onSoundRadarVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_sound_radar"),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            ThemedButton(
                onClick = onShowAllClusters,
                enabled = visibility.hasHiddenPrimaryClusters,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("${tagPrefix}_show_all_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.VisibilityOn,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(viewerStringResource("hud_visibility_show_all_button", "Show Primary HUD"))
            }
        }
    }
}

@Composable
private fun ClusterScaleSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    testTag: String,
) {
    ThemedLabeledSlider(
        label = label,
        value = value,
        onValueChange = { raw ->
            val snapped = ((raw / SCALE_STEP).roundToInt() * SCALE_STEP)
                .coerceIn(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE, HudOverlayLayoutSettings.MAX_CLUSTER_SCALE)
            onValueChange(snapped)
        },
        valueRange = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE..HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
        steps = CLUSTER_SCALE_SLIDER_STEPS,
        unit = SliderValueUnit.PERCENT,
        valueFormatter = { "${(it * 100f).roundToInt()}%" },
        sliderModifier = Modifier.testTag(testTag),
    )
}

private const val DEFAULT_PREVIEW_PHONE_SHORT_EDGE_DP = 360f
private const val DEFAULT_PREVIEW_PHONE_LONG_EDGE_DP = 780f

/**
 * Resolves the virtual viewport dimensions in dp for [HudOverlayLayoutPreview], swapping width
 * and height whenever [orientation] differs from the supplied window orientation and falling back
 * to representative phone dimensions (`360x780dp` portrait / `780x360dp` landscape) when omitted
 * or invalid.
 */
fun resolvePreviewViewportDp(
    orientation: Hud2dLayoutOrientation,
    viewportWidthDp: Float = 0f,
    viewportHeightDp: Float = 0f,
): Pair<Float, Float> {
    val validInput = viewportWidthDp.isFinite() &&
        viewportHeightDp.isFinite() &&
        viewportWidthDp > 0f &&
        viewportHeightDp > 0f
    val rawW = if (validInput) viewportWidthDp else DEFAULT_PREVIEW_PHONE_SHORT_EDGE_DP
    val rawH = if (validInput) viewportHeightDp else DEFAULT_PREVIEW_PHONE_LONG_EDGE_DP
    val shortEdge = minOf(rawW, rawH)
    val longEdge = maxOf(rawW, rawH)
    return when (orientation) {
        Hud2dLayoutOrientation.PORTRAIT -> shortEdge to longEdge
        Hud2dLayoutOrientation.LANDSCAPE -> longEdge to shortEdge
    }
}

/**
 * Projected safe-area guide bounds in preview canvas pixels, derived directly from
 * [WorldHudSlotLayout.compute2dSafeArea] on the resolved virtual viewport using a uniform centered
 * viewport scale factor so cluster aspect ratios match the live 3D viewport.
 */
data class HudOverlayPreviewSafeArea(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val viewportWidthDp: Float,
    val viewportHeightDp: Float,
    val safeAreaDp: HudRect,
    val frameLeft: Float = 0f,
    val frameTop: Float = 0f,
    val frameRight: Float = 0f,
    val frameBottom: Float = 0f,
    val scale: Float = 0f,
    val protectedTopEndBoundsDp: HudRect? = null,
    val protectedTopEndLeft: Float = 0f,
    val protectedTopEndTop: Float = 0f,
    val protectedTopEndRight: Float = 0f,
    val protectedTopEndBottom: Float = 0f,
) {
    val width: Float
        get() = (right - left).coerceAtLeast(0f)

    val height: Float
        get() = (bottom - top).coerceAtLeast(0f)

    val frameWidth: Float
        get() = (frameRight - frameLeft).coerceAtLeast(0f)

    val frameHeight: Float
        get() = (frameBottom - frameTop).coerceAtLeast(0f)

    val protectedTopEndWidth: Float
        get() = (protectedTopEndRight - protectedTopEndLeft).coerceAtLeast(0f)

    val protectedTopEndHeight: Float
        get() = (protectedTopEndBottom - protectedTopEndTop).coerceAtLeast(0f)
}

private fun resolvePreviewSideToolbarReserves(
    normalizedSettings: HudOverlayLayoutSettings,
    toolbarLayout: HudToolbarLayoutSettings,
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    applyOneHandedStacking: Boolean,
    isRtl: Boolean,
): WorldSideToolbarEdgeBandReserves {
    val normalizedToolbar = toolbarLayout.normalized()
    val leftRailButtons = if (applyOneHandedStacking) emptyList() else normalizedToolbar.buttonsFor(HudToolbarDockEdge.LEFT)
    val rightRailButtons = if (applyOneHandedStacking) emptyList() else normalizedToolbar.buttonsFor(HudToolbarDockEdge.RIGHT)
    return resolveWorldSideToolbarEdgeBandReserves(
        visible = !applyOneHandedStacking,
        viewportWidthDp = viewportWidthDp.dp,
        viewportHeightDp = viewportHeightDp.dp,
        leftButtonCount = leftRailButtons.size,
        rightButtonCount = rightRailButtons.size,
        leftDisplayMode = normalizedToolbar.displayModeFor(HudToolbarDockEdge.LEFT),
        rightDisplayMode = normalizedToolbar.displayModeFor(HudToolbarDockEdge.RIGHT),
        sideToolbarScale = normalizedSettings.sideToolbarScale,
        topClearanceDp = HUD_MIN_TOP_BAR_HEIGHT + normalizedSettings.overlayExtraTopInsetDp.dp,
        bottomClearanceDp = computeWorldSideToolbarDockRailBottomClearanceDp(
            HUD_MIN_BOTTOM_BAR_HEIGHT,
            normalizedSettings.overlayExtraBottomInsetDp.dp,
            0.dp,
        ),
        edgePaddingDp = HUD_BOTTOM_CLUSTER_EDGE_PADDING + normalizedSettings.overlayExtraHorizontalInsetDp.dp,
        isRtl = isRtl,
    )
}

private fun resolvePreviewProtectedTopEndBounds(
    normalizedSettings: HudOverlayLayoutSettings,
    viewportWidthDp: Float,
    isRtl: Boolean,
): HudRect = computeProtectedTopEndBounds(
    viewportWidthDp = viewportWidthDp.dp,
    measuredTopEndWidthDp = HUD_MIN_TOP_END_WIDTH,
    measuredTopEndHeightDp = HUD_MIN_TOUCH_TARGET,
    extraHorizontalPadding = normalizedSettings.overlayExtraHorizontalInsetDp.dp,
    extraTopPadding = normalizedSettings.overlayExtraTopInsetDp.dp,
    isRtl = isRtl,
)

/**
 * Computes the preview safe-area guide by calling [WorldHudSlotLayout.compute2dSafeArea] on the
 * resolved virtual viewport (including RTL mirroring and active side-toolbar edge reserves) and
 * projecting its bounds onto the preview canvas using a single uniform scale factor centered
 * inside the preview card.
 */
fun computeHudOverlayPreviewSafeArea(
    settings: HudOverlayLayoutSettings,
    orientation: Hud2dLayoutOrientation,
    canvasWidthPx: Float,
    canvasHeightPx: Float,
    viewportWidthDp: Float = 0f,
    viewportHeightDp: Float = 0f,
    toolbarLayout: HudToolbarLayoutSettings = HudToolbarLayoutSettings.DEFAULT,
    isRtl: Boolean = false,
): HudOverlayPreviewSafeArea {
    val normalized = settings.normalized()
    val (vpW, vpH) = resolvePreviewViewportDp(
        orientation = orientation,
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
    )
    val applyOneHandedStacking = orientation == Hud2dLayoutOrientation.PORTRAIT && normalized.oneHandedMode.isActive
    val sideToolbarReserves = resolvePreviewSideToolbarReserves(
        normalizedSettings = normalized,
        toolbarLayout = toolbarLayout,
        viewportWidthDp = vpW,
        viewportHeightDp = vpH,
        applyOneHandedStacking = applyOneHandedStacking,
        isRtl = isRtl,
    )
    val safeAreaDp = WorldHudSlotLayout.compute2dSafeArea(
        viewportWidthDp = vpW,
        viewportHeightDp = vpH,
        layoutSettings = normalized,
        sideToolbarStartClearanceDp = sideToolbarReserves.leftReservedWidthDp.value,
        sideToolbarEndClearanceDp = sideToolbarReserves.rightReservedWidthDp.value,
        isRtl = isRtl,
    )
    val protectedTopEndBoundsDp = resolvePreviewProtectedTopEndBounds(
        normalizedSettings = normalized,
        viewportWidthDp = vpW,
        isRtl = isRtl,
    )
    if (!canvasWidthPx.isFinite() || !canvasHeightPx.isFinite() || canvasWidthPx <= 0f || canvasHeightPx <= 0f) {
        return HudOverlayPreviewSafeArea(
            left = 0f,
            top = 0f,
            right = 0f,
            bottom = 0f,
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            safeAreaDp = safeAreaDp,
            protectedTopEndBoundsDp = protectedTopEndBoundsDp,
        )
    }
    val scale = minOf(canvasWidthPx / vpW, canvasHeightPx / vpH)
    val frameWidth = vpW * scale
    val frameHeight = vpH * scale
    val frameLeft = (canvasWidthPx - frameWidth) * 0.5f
    val frameTop = (canvasHeightPx - frameHeight) * 0.5f
    val frameRight = frameLeft + frameWidth
    val frameBottom = frameTop + frameHeight
    val left = (frameLeft + safeAreaDp.left * scale).coerceIn(frameLeft, frameRight)
    val top = (frameTop + safeAreaDp.top * scale).coerceIn(frameTop, frameBottom)
    val right = (frameLeft + safeAreaDp.right * scale).coerceIn(left, frameRight)
    val bottom = (frameTop + safeAreaDp.bottom * scale).coerceIn(top, frameBottom)
    val protectedLeft = (frameLeft + protectedTopEndBoundsDp.left * scale).coerceIn(frameLeft, frameRight)
    val protectedTop = (frameTop + protectedTopEndBoundsDp.top * scale).coerceIn(frameTop, frameBottom)
    val protectedRight = (frameLeft + protectedTopEndBoundsDp.right * scale).coerceIn(protectedLeft, frameRight)
    val protectedBottom = (frameTop + protectedTopEndBoundsDp.bottom * scale).coerceIn(protectedTop, frameBottom)
    return HudOverlayPreviewSafeArea(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        viewportWidthDp = vpW,
        viewportHeightDp = vpH,
        safeAreaDp = safeAreaDp,
        frameLeft = frameLeft,
        frameTop = frameTop,
        frameRight = frameRight,
        frameBottom = frameBottom,
        scale = scale,
        protectedTopEndBoundsDp = protectedTopEndBoundsDp,
        protectedTopEndLeft = protectedLeft,
        protectedTopEndTop = protectedTop,
        protectedTopEndRight = protectedRight,
        protectedTopEndBottom = protectedBottom,
    )
}

/**
 * Lightweight preview indicator kinds for active non-cluster overlays rendered in the live 3D
 * viewport (`SoundRadarOverlay` and `WorldInlineSubViewOverlay`).
 */
enum class HudOverlayPreviewIndicatorKind {
    SOUND_RADAR,
    INLINE_CAM_GFX,
}

/**
 * Computed schematic indicator rectangle inside [HudOverlayLayoutPreview] in canvas pixel
 * coordinates for a non-cluster overlay.
 */
data class HudOverlayPreviewIndicator(
    val kind: HudOverlayPreviewIndicatorKind,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val isCircular: Boolean = false,
) {
    val right: Float
        get() = left + width

    val bottom: Float
        get() = top + height
}

/**
 * Computes lightweight preview indicators for active non-cluster overlays (`SoundRadarOverlay`
 * and `WorldInlineSubViewOverlay`) strictly inside the projected safe-area bounds.
 */
fun computeHudOverlayPreviewIndicators(
    settings: HudOverlayLayoutSettings,
    visibility: HudClusterVisibilitySettings?,
    orientation: Hud2dLayoutOrientation,
    canvasWidthPx: Float,
    canvasHeightPx: Float,
    density: Float,
    viewportWidthDp: Float = 0f,
    viewportHeightDp: Float = 0f,
    toolbarLayout: HudToolbarLayoutSettings = HudToolbarLayoutSettings.DEFAULT,
    isRtl: Boolean = false,
): List<HudOverlayPreviewIndicator> {
    if (!canvasWidthPx.isFinite() || !canvasHeightPx.isFinite() || canvasWidthPx <= 0f || canvasHeightPx <= 0f) {
        return emptyList()
    }
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    fun Float.dpToPx(): Float = this * safeDensity

    val normalized = settings.normalized()
    val previewSafeArea = computeHudOverlayPreviewSafeArea(
        settings = normalized,
        orientation = orientation,
        canvasWidthPx = canvasWidthPx,
        canvasHeightPx = canvasHeightPx,
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        toolbarLayout = toolbarLayout,
        isRtl = isRtl,
    )
    val safeLeft = previewSafeArea.left
    val safeTop = previewSafeArea.top
    val safeRight = previewSafeArea.right
    val safeBottom = previewSafeArea.bottom
    val safeWidth = previewSafeArea.width
    val safeHeight = previewSafeArea.height
    if (safeWidth <= 0f || safeHeight <= 0f) return emptyList()

    val applyOneHandedStacking = orientation == Hud2dLayoutOrientation.PORTRAIT && normalized.oneHandedMode.isActive
    val indicators = ArrayList<HudOverlayPreviewIndicator>(2)

    if (visibility?.showSoundRadar == true) {
        val maxDiameter = minOf(safeWidth, safeHeight) * 0.72f
        val minDiameter = minOf(12f.dpToPx(), maxDiameter)
        val diameter = (28f.dpToPx() * normalized.soundRadarScale).coerceIn(minDiameter, maxDiameter)
        val left = (safeLeft + (safeWidth - diameter) * 0.5f).coerceIn(safeLeft, (safeRight - diameter).coerceAtLeast(safeLeft))
        val top = (safeTop + (safeHeight - diameter) * 0.5f).coerceIn(safeTop, (safeBottom - diameter).coerceAtLeast(safeTop))
        indicators += HudOverlayPreviewIndicator(
            kind = HudOverlayPreviewIndicatorKind.SOUND_RADAR,
            left = left,
            top = top,
            width = diameter,
            height = diameter,
            isCircular = true,
        )
    }

    if (visibility?.showInlineCamGfxOverlay == true && !applyOneHandedStacking) {
        val stripMaxW = (safeWidth * 0.44f).coerceAtMost(safeWidth)
        val stripW = (44f.dpToPx()).coerceIn(minOf(18f.dpToPx(), stripMaxW), stripMaxW)
        val stripMaxH = (safeHeight * 0.16f).coerceAtMost(safeHeight)
        val stripH = (6f.dpToPx()).coerceIn(minOf(3f.dpToPx(), stripMaxH), stripMaxH)
        val left = (safeLeft + (safeWidth - stripW) * 0.5f).coerceIn(safeLeft, (safeRight - stripW).coerceAtLeast(safeLeft))
        val desiredTop = safeBottom - (16f.dpToPx()) - stripH
        val top = desiredTop.coerceIn(safeTop, (safeBottom - stripH).coerceAtLeast(safeTop))
        indicators += HudOverlayPreviewIndicator(
            kind = HudOverlayPreviewIndicatorKind.INLINE_CAM_GFX,
            left = left,
            top = top,
            width = stripW,
            height = stripH,
        )
    }

    return indicators
}

/**
 * Computed schematic block rectangle inside [HudOverlayLayoutPreview] in canvas pixel coordinates.
 */
data class HudOverlayPreviewBlock(
    val clusterId: Hud2dClusterId? = null,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val isCircular: Boolean = clusterId == Hud2dClusterId.MOVEMENT_PAD,
    val toolbarDockEdge: HudToolbarDockEdge? = null,
) {
    val right: Float
        get() = left + width

    val bottom: Float
        get() = top + height
}

/**
 * Returns whether [clusterId] should be rendered in [HudOverlayLayoutPreview].
 * [Hud2dClusterId.DESKTOP_CAMERA_HUD] is gated by [isDesktopViewport] (`>= 840dp x 480dp`),
 * matching [isDesktopHudViewport] in the live 3D viewport. When [visibility] is `null`, all
 * viewport-eligible 2D cockpit clusters are rendered.
 */
fun isPreviewClusterVisible(
    clusterId: Hud2dClusterId,
    visibility: HudClusterVisibilitySettings?,
    isDesktopViewport: Boolean = false,
): Boolean {
    if (clusterId == Hud2dClusterId.DESKTOP_CAMERA_HUD && !isDesktopViewport) {
        return false
    }
    if (visibility == null) return true
    return when (clusterId) {
        Hud2dClusterId.TOP_ESSENTIALS -> visibility.showTopEssentialsBar
        Hud2dClusterId.MOVEMENT_PAD -> visibility.showMovementPad
        Hud2dClusterId.ACTION_CLUSTER -> visibility.showActionCluster
        Hud2dClusterId.CHAT_BAR -> visibility.showBottomChatBar
        Hud2dClusterId.MINIMAP -> visibility.showMiniMap
        Hud2dClusterId.PERF_LAG -> visibility.showPerformanceOverlays
        Hud2dClusterId.DESKTOP_CAMERA_HUD -> visibility.showDesktopCameraHud
        Hud2dClusterId.MACRO_STRIP -> visibility.showMacroStrip
        Hud2dClusterId.VOICE_CAPTIONS -> visibility.showVoiceCaptions
        Hud2dClusterId.HOP_ITINERARY -> visibility.showHopItinerary
    }
}

/**
 * Pure geometry solver for [HudOverlayLayoutPreview] that mirrors live 2D HUD cluster placement
 * using [WorldHudSlotLayout.compute2dSafeArea], [WorldHudSlotLayout.solve2dClusterLayout],
 * [isDesktopHudViewport], [HudOverlayLayoutSettings.clusterPositionsFor],
 * [HudClusterVisibilitySettings], [ThumbstickPlacement], and portrait-only one-handed stacking.
 *
 * When portrait one-handed mode is active, saved portrait custom positions are suspended so the
 * preview matches the live World HUD: `ACTION_CLUSTER` and `MOVEMENT_PAD` stack on the active
 * thumb edge, `TOP_ESSENTIALS` relocates inward of the thumb stack as the vertical utility rail,
 * and remaining clusters fall back to [WorldHudSlotLayout.defaultClusterPosition].
 *
 * All returned rectangles are clamped inside the projected safe-area guide even at maximum cluster
 * scale and edge padding.
 */
fun computeHudOverlayPreviewBlocks(
    settings: HudOverlayLayoutSettings,
    visibility: HudClusterVisibilitySettings?,
    thumbstickPlacement: ThumbstickPlacement,
    orientation: Hud2dLayoutOrientation,
    canvasWidthPx: Float,
    canvasHeightPx: Float,
    density: Float,
    toolbarLayout: HudToolbarLayoutSettings = HudToolbarLayoutSettings.DEFAULT,
    viewportWidthDp: Float = 0f,
    viewportHeightDp: Float = 0f,
    isDesktopViewport: Boolean? = null,
    isRtl: Boolean = false,
): List<HudOverlayPreviewBlock> {
    if (!canvasWidthPx.isFinite() || !canvasHeightPx.isFinite() || canvasWidthPx <= 0f || canvasHeightPx <= 0f) {
        return emptyList()
    }
    val normalized = settings.normalized()
    val previewSafeArea = computeHudOverlayPreviewSafeArea(
        settings = normalized,
        orientation = orientation,
        canvasWidthPx = canvasWidthPx,
        canvasHeightPx = canvasHeightPx,
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        toolbarLayout = toolbarLayout,
        isRtl = isRtl,
    )
    val vpW = previewSafeArea.viewportWidthDp
    val vpH = previewSafeArea.viewportHeightDp
    val safeAreaDp = previewSafeArea.safeAreaDp
    val protectedTopEndBoundsDp = previewSafeArea.protectedTopEndBoundsDp
        ?: resolvePreviewProtectedTopEndBounds(
            normalizedSettings = normalized,
            viewportWidthDp = vpW,
            isRtl = isRtl,
        )
    val scale = previewSafeArea.scale
    if (!scale.isFinite() || scale <= 0f) return emptyList()
    val frameLeft = previewSafeArea.frameLeft
    val frameTop = previewSafeArea.frameTop
    val frameRight = previewSafeArea.frameRight
    val frameBottom = previewSafeArea.frameBottom
    val effectiveDesktopViewport = isDesktopViewport ?: isDesktopHudViewport(
        viewportWidthDp = vpW.dp,
        viewportHeightDp = vpH.dp,
    )

    val safeLeft = previewSafeArea.left
    val safeTop = previewSafeArea.top
    val safeRight = previewSafeArea.right
    val safeBottom = previewSafeArea.bottom
    val safeWidth = previewSafeArea.width
    val safeHeight = previewSafeArea.height
    val applyOneHandedStacking = orientation == Hud2dLayoutOrientation.PORTRAIT && normalized.oneHandedMode.isActive
    val sideToolbarReserves = resolvePreviewSideToolbarReserves(
        normalizedSettings = normalized,
        toolbarLayout = toolbarLayout,
        viewportWidthDp = vpW,
        viewportHeightDp = vpH,
        applyOneHandedStacking = applyOneHandedStacking,
        isRtl = isRtl,
    )

    fun projectRailRect(edge: HudToolbarDockEdge, rectDp: HudRect): HudOverlayPreviewBlock {
        val left = (frameLeft + rectDp.left * scale).coerceIn(frameLeft, frameRight)
        val top = (frameTop + rectDp.top * scale).coerceIn(frameTop, frameBottom)
        val right = (frameLeft + rectDp.right * scale).coerceIn(left, frameRight)
        val bottom = (frameTop + rectDp.bottom * scale).coerceIn(top, frameBottom)
        return HudOverlayPreviewBlock(
            clusterId = null,
            left = left,
            top = top,
            width = (right - left).coerceAtLeast(0f),
            height = (bottom - top).coerceAtLeast(0f),
            isCircular = false,
            toolbarDockEdge = edge,
        )
    }

    val railBlocks = ArrayList<HudOverlayPreviewBlock>(2)
    sideToolbarReserves.leftRailBounds?.let { railRect ->
        railBlocks += projectRailRect(HudToolbarDockEdge.LEFT, railRect)
    }
    sideToolbarReserves.rightRailBounds?.let { railRect ->
        railBlocks += projectRailRect(HudToolbarDockEdge.RIGHT, railRect)
    }

    val sideToolbarStartClearanceDp = sideToolbarReserves.leftReservedWidthDp.value
    val sideToolbarEndClearanceDp = sideToolbarReserves.rightReservedWidthDp.value

    fun projectRectToBlock(clusterId: Hud2dClusterId, rectDp: HudRect): HudOverlayPreviewBlock {
        val left = (frameLeft + rectDp.left * scale).coerceIn(safeLeft, safeRight)
        val top = (frameTop + rectDp.top * scale).coerceIn(safeTop, safeBottom)
        val right = (frameLeft + rectDp.right * scale).coerceIn(left, safeRight)
        val bottom = (frameTop + rectDp.bottom * scale).coerceIn(top, safeBottom)
        return HudOverlayPreviewBlock(
            clusterId = clusterId,
            left = left,
            top = top,
            width = (right - left).coerceAtLeast(0f),
            height = (bottom - top).coerceAtLeast(0f),
        )
    }

    val renderOrder = listOf(
        Hud2dClusterId.TOP_ESSENTIALS,
        Hud2dClusterId.PERF_LAG,
        Hud2dClusterId.MINIMAP,
        Hud2dClusterId.DESKTOP_CAMERA_HUD,
        Hud2dClusterId.MACRO_STRIP,
        Hud2dClusterId.VOICE_CAPTIONS,
        Hud2dClusterId.HOP_ITINERARY,
        Hud2dClusterId.CHAT_BAR,
        Hud2dClusterId.MOVEMENT_PAD,
        Hud2dClusterId.ACTION_CLUSTER,
    )

    if (!applyOneHandedStacking) {
        val customPositions = normalized.clusterPositionsFor(orientation)
        val specs = ArrayList<WorldHudSlotLayout.Hud2dClusterLayoutSpec>(renderOrder.size)
        for (clusterId in renderOrder) {
            if (!isPreviewClusterVisible(clusterId, visibility, isDesktopViewport = effectiveDesktopViewport)) continue
            val footprint = estimateHud2dClusterFootprintDp(
                clusterId = clusterId,
                viewportWidthDp = vpW,
                viewportHeightDp = vpH,
                layoutSettings = normalized,
                sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
                sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
            )
            specs += WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = clusterId,
                widthDp = footprint.widthDp.coerceIn(0f, safeAreaDp.width),
                heightDp = footprint.heightDp.coerceIn(0f, safeAreaDp.height),
                customPosition = customPositions[clusterId],
            )
        }
        val solved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            clusters = specs,
            layoutSettings = normalized,
            thumbstickPlacement = thumbstickPlacement,
            protectedTopEndBounds = protectedTopEndBoundsDp,
            fixedObstacles = sideToolbarReserves.activeRailObstacleRects,
            sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
            sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
            isRtl = isRtl,
        )
        return railBlocks + specs.mapNotNull { spec ->
            solved[spec.clusterId]?.let { placement ->
                projectRectToBlock(spec.clusterId, placement.bounds)
            }
        }
    }

    val stackGap = (HUD_SLOT_VERTICAL_GUTTER.value * scale).coerceAtLeast(1f)
    val maxHalfW = ((safeWidth - stackGap * 2f) * 0.48f).coerceIn(0f, safeWidth)
    fun oneHandedClusterSizePx(clusterId: Hud2dClusterId): Pair<Float, Float> {
        val footprint = estimateHud2dClusterFootprintDp(
            clusterId = clusterId,
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            layoutSettings = normalized,
        )
        val w = (footprint.widthDp * scale).coerceIn(0f, safeWidth)
        val h = (footprint.heightDp * scale).coerceIn(0f, safeHeight)
        return w to h
    }

    val (_, chatH) = oneHandedClusterSizePx(Hud2dClusterId.CHAT_BAR)
    val (moveSizeRaw, _) = oneHandedClusterSizePx(Hud2dClusterId.MOVEMENT_PAD)
    val moveSize = moveSizeRaw.coerceAtMost(minOf(maxHalfW, safeHeight * 0.36f))
    val (actionWRaw, actionHRaw) = oneHandedClusterSizePx(Hud2dClusterId.ACTION_CLUSTER)
    val actionW = actionWRaw.coerceAtMost(maxHalfW)
    val actionH = actionHRaw.coerceAtMost(safeHeight * 0.34f)
    val chatVisible = isPreviewClusterVisible(Hud2dClusterId.CHAT_BAR, visibility, isDesktopViewport = effectiveDesktopViewport)
    val moveVisible = isPreviewClusterVisible(Hud2dClusterId.MOVEMENT_PAD, visibility, isDesktopViewport = effectiveDesktopViewport)
    val actionVisible = isPreviewClusterVisible(Hud2dClusterId.ACTION_CLUSTER, visibility, isDesktopViewport = effectiveDesktopViewport)
    val outerStackWidth = maxOf(if (moveVisible) moveSize else 0f, if (actionVisible) actionW else 0f)
    val oneHandedBottomAnchor = if (chatVisible) {
        (safeBottom - chatH - stackGap).coerceAtLeast(safeTop)
    } else {
        safeBottom
    }
    val oneHandedMoveTop = (oneHandedBottomAnchor - moveSize).coerceIn(
        safeTop,
        (safeBottom - moveSize).coerceAtLeast(safeTop),
    )

    val blocks = ArrayList<HudOverlayPreviewBlock>(renderOrder.size + railBlocks.size)
    blocks.addAll(railBlocks)
    for (clusterId in renderOrder) {
        if (!isPreviewClusterVisible(clusterId, visibility, isDesktopViewport = effectiveDesktopViewport)) continue
        if (clusterId == Hud2dClusterId.TOP_ESSENTIALS) {
            val (rawW, rawH) = oneHandedClusterSizePx(clusterId)
            val railWMax = (safeWidth - outerStackWidth - if (outerStackWidth > 0f) stackGap else 0f)
                .coerceIn(0f, maxHalfW.coerceAtMost(safeWidth))
            val railHMax = (safeHeight * 0.42f).coerceAtMost(safeHeight)
            val w = rawH.coerceIn(0f, railWMax)
            val h = maxOf(rawW, w * 1.5f).coerceIn(0f, railHMax)
            val maxLeft = (safeRight - w).coerceAtLeast(safeLeft)
            val maxTop = (safeBottom - h).coerceAtLeast(safeTop)
            val railGap = if (outerStackWidth > 0f) stackGap else 0f
            val railLeft = when (normalized.oneHandedMode) {
                OneHandedHudMode.RIGHT_THUMB -> (safeRight - outerStackWidth - railGap - w).coerceIn(safeLeft, maxLeft)
                OneHandedHudMode.LEFT_THUMB -> (safeLeft + outerStackWidth + railGap).coerceIn(safeLeft, maxLeft)
                OneHandedHudMode.OFF -> safeLeft
            }
            blocks += HudOverlayPreviewBlock(
                clusterId = clusterId,
                left = railLeft,
                top = (oneHandedBottomAnchor - h).coerceIn(safeTop, maxTop),
                width = w,
                height = h,
            )
        } else if (clusterId == Hud2dClusterId.MOVEMENT_PAD || clusterId == Hud2dClusterId.ACTION_CLUSTER) {
            val blockW = if (clusterId == Hud2dClusterId.MOVEMENT_PAD) moveSize else actionW
            val blockH = if (clusterId == Hud2dClusterId.MOVEMENT_PAD) moveSize else actionH
            val maxLeft = (safeRight - blockW).coerceAtLeast(safeLeft)
            val maxTop = (safeBottom - blockH).coerceAtLeast(safeTop)
            val stackedLeft = when (normalized.oneHandedMode) {
                OneHandedHudMode.RIGHT_THUMB -> maxLeft
                OneHandedHudMode.LEFT_THUMB -> safeLeft
                OneHandedHudMode.OFF -> safeLeft
            }
            val stackedTop = if (clusterId == Hud2dClusterId.MOVEMENT_PAD) {
                oneHandedMoveTop
            } else {
                val anchor = if (moveVisible) oneHandedMoveTop - stackGap else oneHandedBottomAnchor
                (anchor - blockH).coerceIn(safeTop, maxTop)
            }
            blocks += HudOverlayPreviewBlock(
                clusterId = clusterId,
                left = stackedLeft,
                top = stackedTop,
                width = blockW,
                height = blockH,
            )
        } else {
            val footprint = estimateHud2dClusterFootprintDp(
                clusterId = clusterId,
                viewportWidthDp = vpW,
                viewportHeightDp = vpH,
                layoutSettings = normalized,
            )
            val pos = WorldHudSlotLayout.defaultClusterPosition(
                clusterId = clusterId,
                thumbstickPlacement = thumbstickPlacement,
            ).clamped()
            val boundsDp = WorldHudSlotLayout.resolveClusterBounds(
                position = pos,
                clusterWidthDp = footprint.widthDp.coerceIn(0f, safeAreaDp.width),
                clusterHeightDp = footprint.heightDp.coerceIn(0f, safeAreaDp.height),
                safeArea = safeAreaDp,
                protectedTopEndBounds = protectedTopEndBoundsDp,
            )
            blocks += projectRectToBlock(clusterId, boundsDp)
        }
    }
    return blocks
}

/**
 * Compact schematic preview illustrating how per-cluster 2D HUD scales, edge padding,
 * custom grid positions, cluster visibility, and handedness reposition and resize 2D cockpit
 * clusters inside the viewport.
 */
@Composable
private fun HudOverlayLayoutPreview(
    settings: HudOverlayLayoutSettings,
    visibility: HudClusterVisibilitySettings?,
    thumbstickPlacement: ThumbstickPlacement,
    previewOrientation: Hud2dLayoutOrientation,
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    modifier: Modifier = Modifier,
    toolbarLayout: HudToolbarLayoutSettings = HudToolbarLayoutSettings.DEFAULT,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val previewStyle = remember(layout, look, cs) {
        resolveHudOverlayLayoutPreviewStyle(
            layout = layout,
            look = look,
            colorScheme = cs,
        )
    }
    val shapePath = remember { Path() }
    val localDensity = LocalDensity.current
    val safeAreaStroke = remember(localDensity, previewStyle.safeAreaStrokeWidth) {
        with(localDensity) {
            Stroke(
                width = previewStyle.safeAreaStrokeWidth.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
            )
        }
    }
    val indicatorStroke = remember(localDensity, previewStyle.indicatorStrokeWidth) {
        with(localDensity) {
            Stroke(
                width = previewStyle.indicatorStrokeWidth.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f), 0f),
            )
        }
    }
    val (resolvedViewportWidthDp, resolvedViewportHeightDp) = resolvePreviewViewportDp(
        orientation = previewOrientation,
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
    )
    val isDesktopViewport = isDesktopHudViewport(
        viewportWidthDp = resolvedViewportWidthDp.dp,
        viewportHeightDp = resolvedViewportHeightDp.dp,
    )
    val orientationLabel = hud2dOrientationLabel(previewOrientation)
    val visibleClusterCount = Hud2dClusterId.entries.count {
        isPreviewClusterVisible(it, visibility, isDesktopViewport = isDesktopViewport)
    }
    val previewCd = viewerStringResource(
        "hud_layout_preview_cd", "%1\$s HUD overlay layout preview (visible: %2\$d/%7\$d), scale %3\$d%%, padding horizontal %4\$d%%, top %5\$d%%, bottom %6\$d%%",
        orientationLabel,
        visibleClusterCount,
        settings.globalScalePercent,
        settings.horizontalPaddingPercent,
        settings.topPaddingPercent,
        settings.bottomPaddingPercent,
        Hud2dClusterId.entries.size,
    )

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLowest,
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { contentDescription = previewCd },
    ) {
        val contentCs = MaterialTheme.colorScheme
        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val highContrast = LocalHighContrastEnabled.current || look.highContrast
        val previewBackdrop = previewStyle.frameFillColor
        val soundRadarColor = ColorContrast.resolveNonTextAccent(
            candidate = contentCs.secondary,
            backdrop = previewBackdrop,
            preferredTintWeight = 0.55f,
            highContrast = highContrast,
        )
        val perfLagBlockColor = ColorContrast.resolveNonTextAccent(
            candidate = contentCs.outline,
            backdrop = previewBackdrop,
            preferredTintWeight = 0.72f,
            highContrast = highContrast,
        )
        val previewCanvasMinHeight = if (previewOrientation == Hud2dLayoutOrientation.PORTRAIT) {
            148.dp
        } else {
            116.dp
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = previewCanvasMinHeight)
                .padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
        ) {
            val frameCornerPx = previewStyle.frameCornerDp.toPx()
            val safeAreaCornerPx = previewStyle.safeAreaCornerDp.toPx()
            val blockCornerPx = previewStyle.blockCornerDp.toPx()
            val safeArea = computeHudOverlayPreviewSafeArea(
                settings = settings,
                orientation = previewOrientation,
                canvasWidthPx = size.width,
                canvasHeightPx = size.height,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                toolbarLayout = toolbarLayout,
                isRtl = isRtl,
            )

            // Outer viewport frame preserving target viewport aspect ratio
            drawHudOverlayFrame(
                cornerStyle = previewStyle.cornerStyle,
                path = shapePath,
                color = previewStyle.frameFillColor,
                topLeft = Offset(safeArea.frameLeft, safeArea.frameTop),
                size = Size(safeArea.frameWidth, safeArea.frameHeight),
                cornerSizePx = frameCornerPx,
                chamferMode = previewStyle.chamferMode,
            )

            // Padded safe-area guide projected from WorldHudSlotLayout.compute2dSafeArea
            drawHudOverlayFrame(
                cornerStyle = previewStyle.cornerStyle,
                path = shapePath,
                color = contentCs.primary.copy(alpha = 0.09f),
                topLeft = Offset(safeArea.left, safeArea.top),
                size = Size(safeArea.width, safeArea.height),
                cornerSizePx = safeAreaCornerPx,
                chamferMode = previewStyle.chamferMode,
            )
            drawHudOverlayFrame(
                cornerStyle = previewStyle.cornerStyle,
                path = shapePath,
                color = previewStyle.safeAreaBorderColor,
                topLeft = Offset(safeArea.left, safeArea.top),
                size = Size(safeArea.width, safeArea.height),
                cornerSizePx = safeAreaCornerPx,
                stroke = safeAreaStroke,
                chamferMode = previewStyle.chamferMode,
            )

            // Protected top-end keep-out cue (Zen toggle / notification bell / MCP kill switch)
            if (safeArea.protectedTopEndWidth > 0f && safeArea.protectedTopEndHeight > 0f) {
                drawHudOverlayFrame(
                    cornerStyle = previewStyle.cornerStyle,
                    path = shapePath,
                    color = contentCs.outline.copy(alpha = 0.14f),
                    topLeft = Offset(safeArea.protectedTopEndLeft, safeArea.protectedTopEndTop),
                    size = Size(safeArea.protectedTopEndWidth, safeArea.protectedTopEndHeight),
                    cornerSizePx = blockCornerPx,
                    chamferMode = previewStyle.chamferMode,
                )
                drawHudOverlayFrame(
                    cornerStyle = previewStyle.cornerStyle,
                    path = shapePath,
                    color = perfLagBlockColor,
                    topLeft = Offset(safeArea.protectedTopEndLeft, safeArea.protectedTopEndTop),
                    size = Size(safeArea.protectedTopEndWidth, safeArea.protectedTopEndHeight),
                    cornerSizePx = blockCornerPx,
                    stroke = indicatorStroke,
                    chamferMode = previewStyle.chamferMode,
                )
            }

            // Lightweight non-cluster overlay cues (Sound Radar, Inline CAM/GFX); active side dock
            // rails are rendered exclusively from previewBlocks below.
            val previewIndicators = computeHudOverlayPreviewIndicators(
                settings = settings,
                visibility = visibility,
                orientation = previewOrientation,
                canvasWidthPx = size.width,
                canvasHeightPx = size.height,
                density = density,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                toolbarLayout = toolbarLayout,
                isRtl = isRtl,
            )
            for (indicator in previewIndicators) {
                when (indicator.kind) {
                    HudOverlayPreviewIndicatorKind.SOUND_RADAR -> {
                        drawOval(
                            color = soundRadarColor,
                            topLeft = Offset(indicator.left, indicator.top),
                            size = Size(indicator.width, indicator.height),
                            style = indicatorStroke,
                        )
                    }

                    HudOverlayPreviewIndicatorKind.INLINE_CAM_GFX -> {
                        drawHudOverlayFrame(
                            cornerStyle = previewStyle.cornerStyle,
                            path = shapePath,
                            color = contentCs.primary.copy(alpha = 0.28f),
                            topLeft = Offset(indicator.left, indicator.top),
                            size = Size(indicator.width, indicator.height),
                            cornerSizePx = blockCornerPx,
                            chamferMode = previewStyle.chamferMode,
                        )
                        drawHudOverlayFrame(
                            cornerStyle = previewStyle.cornerStyle,
                            path = shapePath,
                            color = contentCs.primary.copy(alpha = 0.65f),
                            topLeft = Offset(indicator.left, indicator.top),
                            size = Size(indicator.width, indicator.height),
                            cornerSizePx = blockCornerPx,
                            stroke = Stroke(width = 0.75.dp.toPx()),
                            chamferMode = previewStyle.chamferMode,
                        )
                    }
                }
            }

            // Per-cluster 2D HUD schematic blocks inside the safe area
            val previewBlocks = computeHudOverlayPreviewBlocks(
                settings = settings,
                visibility = visibility,
                thumbstickPlacement = thumbstickPlacement,
                orientation = previewOrientation,
                canvasWidthPx = size.width,
                canvasHeightPx = size.height,
                density = density,
                toolbarLayout = toolbarLayout,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                isDesktopViewport = isDesktopViewport,
                isRtl = isRtl,
            )
            for (block in previewBlocks) {
                val blockColor = when (block.clusterId) {
                    Hud2dClusterId.TOP_ESSENTIALS -> contentCs.primary.copy(alpha = 0.88f)

                    Hud2dClusterId.PERF_LAG -> perfLagBlockColor

                    Hud2dClusterId.MINIMAP -> contentCs.tertiary.copy(alpha = 0.85f)

                    Hud2dClusterId.CHAT_BAR -> contentCs.secondary.copy(alpha = 0.88f)

                    Hud2dClusterId.MOVEMENT_PAD -> contentCs.primary.copy(alpha = 0.72f)

                    Hud2dClusterId.ACTION_CLUSTER -> contentCs.tertiary.copy(alpha = 0.72f)

                    Hud2dClusterId.DESKTOP_CAMERA_HUD -> contentCs.secondary.copy(alpha = 0.72f)

                    Hud2dClusterId.MACRO_STRIP -> contentCs.secondary.copy(alpha = 0.78f)

                    Hud2dClusterId.VOICE_CAPTIONS -> contentCs.primary.copy(alpha = 0.78f)

                    Hud2dClusterId.HOP_ITINERARY -> contentCs.tertiary.copy(alpha = 0.78f)

                    null -> if (block.toolbarDockEdge == HudToolbarDockEdge.RIGHT) {
                        contentCs.tertiary.copy(alpha = 0.68f)
                    } else {
                        contentCs.primary.copy(alpha = 0.68f)
                    }
                }
                if (block.isCircular) {
                    drawOval(
                        color = blockColor,
                        topLeft = Offset(block.left, block.top),
                        size = Size(block.width, block.height),
                    )
                } else {
                    drawHudOverlayFrame(
                        cornerStyle = previewStyle.cornerStyle,
                        path = shapePath,
                        color = blockColor,
                        topLeft = Offset(block.left, block.top),
                        size = Size(block.width, block.height),
                        cornerSizePx = blockCornerPx,
                        chamferMode = previewStyle.chamferMode,
                    )
                }
            }
        }
    }
}

@Composable
private fun hud2dOrientationLabel(orientation: Hud2dLayoutOrientation): String = when (orientation) {
    Hud2dLayoutOrientation.PORTRAIT -> viewerStringResource("hud_layout_orientation_portrait", "Portrait")
    Hud2dLayoutOrientation.LANDSCAPE -> viewerStringResource("hud_layout_orientation_landscape", "Landscape")
}

fun oneHandedModeLabelRes(mode: OneHandedHudMode): Int = when (mode) {
    OneHandedHudMode.OFF -> ViewerResourceBridge.stringResByName("hud_layout_one_handed_off", "Off")
    OneHandedHudMode.LEFT_THUMB -> FeatureSettingsR.string.hud_layout_one_handed_left
    OneHandedHudMode.RIGHT_THUMB -> FeatureSettingsR.string.hud_layout_one_handed_right
}

private fun presetLabelRes(preset: HudOverlayPaddingPreset): Int = when (preset) {
    HudOverlayPaddingPreset.NONE -> FeatureSettingsR.string.hud_layout_padding_preset_none
    HudOverlayPaddingPreset.COMPACT -> ViewerResourceBridge.stringResByName("hud_layout_padding_preset_compact", "Compact")
    HudOverlayPaddingPreset.COMFORTABLE -> FeatureSettingsR.string.hud_layout_padding_preset_comfortable
    HudOverlayPaddingPreset.SAFE_INSET -> FeatureSettingsR.string.hud_layout_padding_preset_safe_inset
}

@Composable
private fun hud2dGridDensityPresetLabel(density: Hud2dGridDensity): String = when (density) {
    Hud2dGridDensity.COARSE -> viewerStringResource("hud_layout_grid_density_coarse", "4×4")
    Hud2dGridDensity.STANDARD -> viewerStringResource("hud_layout_grid_density_standard", "6×6")
    Hud2dGridDensity.FINE -> viewerStringResource("hud_layout_grid_density_fine", "8×8")
    Hud2dGridDensity.ULTRA_FINE -> viewerStringResource("hud_layout_grid_density_ultra_fine", "12×12")
}
