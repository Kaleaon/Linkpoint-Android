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
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudClusterVisibilitySettings
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudOverlayPaddingPreset
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.HudToolbarLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlin.math.roundToInt

private const val SCALE_STEP = 0.05f
private const val PADDING_STEP = 0.02f
private const val SCALE_SLIDER_STEPS = 24 // 0.50..1.75 in 0.05 (5%) increments
private const val CLUSTER_SCALE_SLIDER_STEPS = 12 // 0.75..1.40 in 0.05 (5%) increments
private const val PADDING_SLIDER_STEPS = 14 // 0.00..0.30 in 0.02 (2%) increments

/**
 * Clamps a [LayoutPack] corner token to `[0.dp, maxCap]` so sharp `0.dp` packs render exact
 * square Canvas geometry while pill/expressive packs (e.g., LCARS `999.dp`) stay bounded.
 */
fun resolveHud2dEditorCornerRadius(token: Dp, maxCap: Dp): Dp = token.coerceIn(0.dp, maxCap)

fun resolveHudOverlayCornerStyle(
    layout: LayoutPack,
    look: ResolvedLook,
): HudOverlayCornerStyle = when {
    layout.look.card == CardStyle.CHAMFER || look.look.card == CardStyle.CHAMFER -> HudOverlayCornerStyle.CHAMFER
    layout.collapsesToZeroCornerRadius -> HudOverlayCornerStyle.SHARP
    else -> HudOverlayCornerStyle.ROUNDED
}

data class HudOverlayLayoutPreviewStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val frameCornerDp: Dp,
    val safeAreaCornerDp: Dp,
    val blockCornerDp: Dp,
    val frameFillColor: Color,
    val safeAreaBorderColor: Color,
)

fun resolveHudOverlayLayoutPreviewStyle(
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
): HudOverlayLayoutPreviewStyle {
    val cornerStyle = resolveHudOverlayCornerStyle(layout, look)
    val frameFillColor = colorScheme.surfaceContainerLow
    val rawSafeAreaBorder = if (cornerStyle == HudOverlayCornerStyle.CHAMFER) {
        (look.panelBorder?.brush as? SolidColor)?.value ?: look.controlBorder
    } else {
        colorScheme.primary
    }
    val safeAreaBorderColor = ColorContrast.ensureMinContrast(
        fg = rawSafeAreaBorder,
        bg = frameFillColor,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return when (cornerStyle) {
        HudOverlayCornerStyle.CHAMFER -> HudOverlayLayoutPreviewStyle(
            cornerStyle = cornerStyle,
            frameCornerDp = layout.cornerSmall.coerceAtLeast(6.dp),
            safeAreaCornerDp = layout.cornerSmall.coerceAtLeast(4.dp),
            blockCornerDp = layout.cornerSmall.coerceIn(2.dp, 3.dp),
            frameFillColor = frameFillColor,
            safeAreaBorderColor = safeAreaBorderColor,
        )

        HudOverlayCornerStyle.SHARP -> HudOverlayLayoutPreviewStyle(
            cornerStyle = cornerStyle,
            frameCornerDp = 0.dp,
            safeAreaCornerDp = 0.dp,
            blockCornerDp = 0.dp,
            frameFillColor = frameFillColor,
            safeAreaBorderColor = safeAreaBorderColor,
        )

        HudOverlayCornerStyle.ROUNDED -> HudOverlayLayoutPreviewStyle(
            cornerStyle = cornerStyle,
            frameCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 6.dp),
            safeAreaCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 4.dp),
            blockCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 3.dp),
            frameFillColor = frameFillColor,
            safeAreaBorderColor = safeAreaBorderColor,
        )
    }
}

data class Hud2dClusterOutlineStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val outlineCornerDp: Dp,
)

fun resolveHud2dClusterOutlineStyle(
    layout: LayoutPack,
    look: ResolvedLook,
): Hud2dClusterOutlineStyle = when (val cornerStyle = resolveHudOverlayCornerStyle(layout, look)) {
    HudOverlayCornerStyle.CHAMFER -> Hud2dClusterOutlineStyle(
        cornerStyle = cornerStyle,
        outlineCornerDp = layout.cornerMedium.coerceAtLeast(6.dp),
    )

    HudOverlayCornerStyle.SHARP -> Hud2dClusterOutlineStyle(
        cornerStyle = cornerStyle,
        outlineCornerDp = 0.dp,
    )

    HudOverlayCornerStyle.ROUNDED -> Hud2dClusterOutlineStyle(
        cornerStyle = cornerStyle,
        outlineCornerDp = resolveHud2dEditorCornerRadius(layout.cornerMedium, 10.dp),
    )
}

fun DrawScope.drawHudOverlayFrame(
    cornerStyle: HudOverlayCornerStyle,
    path: Path,
    color: Color,
    topLeft: Offset,
    size: Size,
    cornerSizePx: Float,
    stroke: Stroke? = null,
) {
    when (cornerStyle) {
        HudOverlayCornerStyle.CHAMFER -> {
            buildChamferedRectPath(
                path = path,
                left = topLeft.x,
                top = topLeft.y,
                width = size.width,
                height = size.height,
                cutPx = cornerSizePx,
            )
            drawPath(path = path, color = color, style = stroke ?: Fill)
        }

        HudOverlayCornerStyle.SHARP -> {
            drawRect(
                color = color,
                topLeft = topLeft,
                size = size,
                style = stroke ?: Fill,
            )
        }

        HudOverlayCornerStyle.ROUNDED -> {
            drawRoundRect(
                color = color,
                topLeft = topLeft,
                size = size,
                cornerRadius = CornerRadius(cornerSizePx, cornerSizePx),
                style = stroke ?: Fill,
            )
        }
    }
}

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

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_controls"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        if (showSummary) {
            Text(
                text = viewerStringResource("hud_layout_panel_summary", "Resize worn HUDs globally and adjust viewport edge padding so overlays stay clear of notches, curved bezels, and bottom controls."),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }

        HudOverlayLayoutPreview(
            settings = normalized,
            visibility = visibility,
            toolbarLayout = toolbarLayout,
            thumbstickPlacement = thumbstickPlacement,
            previewOrientation = previewOrientation,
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
                text = viewerStringResource("hud_layout_one_handed_summary", "Dock movement, actions, utilities, and banners into one lower corner on portrait phones"),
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

        ThemedLabeledSlider(
            label = viewerStringResource("hud_layout_global_scale_label", "Global HUD Scale"),
            summary = viewerStringResource("hud_layout_global_scale_summary", "Applies across all worn HUD overlays alongside any per-HUD pinch scaling."),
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

        Text(
            text = viewerStringResource("hud_layout_cluster_scales_label", "2D HUD Cluster Scales"),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = cs.onSurface,
        )

        ClusterScaleSlider(
            label = viewerStringResource("hud_layout_cluster_top_essentials_label", "Top Essentials"),
            value = normalized.topEssentialsScale,
            onValueChange = onTopEssentialsScaleChange,
            testTag = "${tagPrefix}_top_essentials_scale_slider",
        )
        ClusterScaleSlider(
            label = viewerStringResource("hud_layout_cluster_movement_pad_label", "Movement Pad"),
            value = normalized.movementPadScale,
            onValueChange = onMovementPadScaleChange,
            testTag = "${tagPrefix}_movement_pad_scale_slider",
        )
        ClusterScaleSlider(
            label = viewerStringResource("hud_layout_cluster_action_cluster_label", "Action Cluster"),
            value = normalized.actionClusterScale,
            onValueChange = onActionClusterScaleChange,
            testTag = "${tagPrefix}_action_cluster_scale_slider",
        )
        ClusterScaleSlider(
            label = viewerStringResource("hud_layout_cluster_chat_bar_label", "Chat Bar"),
            value = normalized.chatBarScale,
            onValueChange = onChatBarScaleChange,
            testTag = "${tagPrefix}_chat_bar_scale_slider",
        )
        ClusterScaleSlider(
            label = viewerStringResource("hud_layout_cluster_minimap_label", "Minimap"),
            value = normalized.minimapScale,
            onValueChange = onMinimapScaleChange,
            testTag = "${tagPrefix}_minimap_scale_slider",
        )
        ClusterScaleSlider(
            label = viewerStringResource("hud_layout_cluster_perf_overlay_label", "Perf Overlay"),
            value = normalized.perfOverlayScale,
            onValueChange = onPerfOverlayScaleChange,
            testTag = "${tagPrefix}_perf_overlay_scale_slider",
        )
        ClusterScaleSlider(
            label = viewerStringResource("hud_layout_cluster_desktop_camera_hud_label", "Desktop Camera HUD"),
            value = normalized.desktopCameraHudScale,
            onValueChange = onDesktopCameraHudScaleChange,
            testTag = "${tagPrefix}_desktop_camera_hud_scale_slider",
        )
        ClusterScaleSlider(
            label = viewerStringResource("hud_layout_cluster_macro_strip_label", "Macro Strip"),
            value = normalized.macroStripScale,
            onValueChange = onMacroStripScaleChange,
            testTag = "${tagPrefix}_macro_strip_scale_slider",
        )
        ClusterScaleSlider(
            label = viewerStringResource("hud_layout_cluster_voice_captions_label", "Voice Captions"),
            value = normalized.voiceCaptionsScale,
            onValueChange = onVoiceCaptionsScaleChange,
            testTag = "${tagPrefix}_voice_captions_scale_slider",
        )
        ClusterScaleSlider(
            label = viewerStringResource("hud_layout_cluster_hop_itinerary_label", "Hop Itinerary"),
            value = normalized.hopItineraryScale,
            onValueChange = onHopItineraryScaleChange,
            testTag = "${tagPrefix}_hop_itinerary_scale_slider",
        )
        ClusterScaleSlider(
            label = viewerStringResource("hud_layout_cluster_sound_radar_label", "Sound Radar"),
            value = normalized.soundRadarScale,
            onValueChange = onSoundRadarScaleChange,
            testTag = "${tagPrefix}_sound_radar_scale_slider",
        )
        ClusterScaleSlider(
            label = viewerStringResource("hud_layout_cluster_side_toolbar_label", "Side toolbar rails"),
            value = normalized.sideToolbarScale,
            onValueChange = onSideToolbarScaleChange,
            testTag = "${tagPrefix}_side_toolbar_scale_slider",
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = viewerStringResource("hud_layout_padding_presets_label", "Edge Padding Presets"),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = cs.onSurface,
            )
            if (activePreset == null) {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = cs.secondaryContainer,
                    contentColor = cs.onSecondaryContainer,
                    modifier = Modifier.testTag("${tagPrefix}_padding_custom_badge"),
                ) {
                    Text(
                        text = viewerStringResource("hud_layout_padding_custom_badge", "Custom"),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
                    )
                }
            }
        }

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

        ThemedLabeledSlider(
            label = viewerStringResource("hud_layout_padding_horizontal_label", "Horizontal Padding"),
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
            label = viewerStringResource("hud_layout_padding_top_label", "Top Padding"),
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
            label = viewerStringResource("hud_layout_padding_bottom_label", "Bottom Padding"),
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
                    Spacer(Modifier.width(6.dp))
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
                Spacer(Modifier.width(6.dp))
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_visibility_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        ThemedSectionTitle(viewerStringResource("hud_visibility_section_title", "2D HUD Visibility"))
        ThemedSwitchRow(
            title = viewerStringResource("hud_visibility_top_bar_title", "Top Essentials Bar"),
            summary = viewerStringResource("hud_visibility_top_bar_summary", "Audio, Voice, Quick Prefs, and Tools pills"),
            checked = visibility.showTopEssentialsBar,
            onCheckedChange = onTopEssentialsBarVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_top_bar"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("hud_visibility_movement_pad_title", "Movement Pad"),
            summary = viewerStringResource("hud_visibility_movement_pad_summary", "On-screen joystick or directional buttons"),
            checked = visibility.showMovementPad,
            onCheckedChange = onMovementPadVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_movement_pad"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("hud_visibility_action_cluster_title", "Action Cluster"),
            summary = viewerStringResource("hud_visibility_action_cluster_summary", "Fly, Camera, and worn HUD controls"),
            checked = visibility.showActionCluster,
            onCheckedChange = onActionClusterVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_action_cluster"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("hud_visibility_bottom_chat_bar_title", "Bottom Chat Bar"),
            summary = viewerStringResource("hud_visibility_bottom_chat_bar_summary", "Local chat composer and quick history"),
            checked = visibility.showBottomChatBar,
            onCheckedChange = onBottomChatBarVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_bottom_chat_bar"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("hud_visibility_minimap_title", "Mini-Map"),
            summary = viewerStringResource("hud_visibility_minimap_summary", "Floating 3D region mini-map overlay"),
            checked = visibility.showMiniMap,
            onCheckedChange = onMiniMapVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_minimap"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("hud_visibility_performance_title", "Performance Overlays"),
            summary = viewerStringResource("hud_visibility_performance_summary", "Render stats, FPS monitor, and lag meter"),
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
                title = viewerStringResource("hud_visibility_desktop_camera_hud_title", "Desktop Camera HUD"),
                summary = viewerStringResource("hud_visibility_desktop_camera_hud_summary", "Floating desktop orbit and look camera pad"),
                checked = visibility.showDesktopCameraHud,
                onCheckedChange = onDesktopCameraHudVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_desktop_camera_hud"),
            )
        }
        if (onMacroStripVisibleChange != null) {
            ThemedSwitchRow(
                title = viewerStringResource("hud_visibility_macro_strip_title", "HUD Macro Strip"),
                summary = viewerStringResource("hud_visibility_macro_strip_summary", "Pinned one-tap worn HUD macro shortcut chips"),
                checked = visibility.showMacroStrip,
                onCheckedChange = onMacroStripVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_macro_strip"),
            )
        }
        if (onVoiceCaptionsVisibleChange != null) {
            ThemedSwitchRow(
                title = viewerStringResource("hud_visibility_voice_captions_title", "Voice Live Captions"),
                summary = viewerStringResource("hud_visibility_voice_captions_summary", "Live on-screen speech captions during voice sessions"),
                checked = visibility.showVoiceCaptions,
                onCheckedChange = onVoiceCaptionsVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_voice_captions"),
            )
        }
        if (onHopItineraryVisibleChange != null) {
            ThemedSwitchRow(
                title = viewerStringResource("hud_visibility_hop_itinerary_title", "Hop Itinerary Pill"),
                summary = viewerStringResource("hud_visibility_hop_itinerary_summary", "Active multi-stop region tour progress pill"),
                checked = visibility.showHopItinerary,
                onCheckedChange = onHopItineraryVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_hop_itinerary"),
            )
        }
        if (onSoundRadarVisibleChange != null) {
            ThemedSwitchRow(
                title = viewerStringResource("hud_visibility_sound_radar_title", "Sound Radar Overlay"),
                summary = viewerStringResource("hud_visibility_sound_radar_summary", "Full-viewport directional sound radar ring and edge captions"),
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
                Spacer(Modifier.width(6.dp))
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
 * [WorldHudSlotLayout.compute2dSafeArea] on the resolved virtual viewport.
 */
data class HudOverlayPreviewSafeArea(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val viewportWidthDp: Float,
    val viewportHeightDp: Float,
    val safeAreaDp: HudRect,
) {
    val width: Float
        get() = (right - left).coerceAtLeast(0f)

    val height: Float
        get() = (bottom - top).coerceAtLeast(0f)
}

/**
 * Computes the preview safe-area guide by calling [WorldHudSlotLayout.compute2dSafeArea] on the
 * resolved virtual viewport and projecting its normalized bounds onto the preview canvas.
 */
fun computeHudOverlayPreviewSafeArea(
    settings: HudOverlayLayoutSettings,
    orientation: Hud2dLayoutOrientation,
    canvasWidthPx: Float,
    canvasHeightPx: Float,
    viewportWidthDp: Float = 0f,
    viewportHeightDp: Float = 0f,
): HudOverlayPreviewSafeArea {
    val (vpW, vpH) = resolvePreviewViewportDp(
        orientation = orientation,
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
    )
    val safeAreaDp = WorldHudSlotLayout.compute2dSafeArea(
        viewportWidthDp = vpW,
        viewportHeightDp = vpH,
        layoutSettings = settings,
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
        )
    }
    val scaleX = canvasWidthPx / vpW
    val scaleY = canvasHeightPx / vpH
    val left = (safeAreaDp.left * scaleX).coerceIn(0f, canvasWidthPx)
    val top = (safeAreaDp.top * scaleY).coerceIn(0f, canvasHeightPx)
    val right = (safeAreaDp.right * scaleX).coerceIn(left, canvasWidthPx)
    val bottom = (safeAreaDp.bottom * scaleY).coerceIn(top, canvasHeightPx)
    return HudOverlayPreviewSafeArea(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        viewportWidthDp = vpW,
        viewportHeightDp = vpH,
        safeAreaDp = safeAreaDp,
    )
}

/**
 * Lightweight preview indicator kinds for active non-cluster overlays rendered in the live 3D
 * viewport (`SoundRadarOverlay`, `WorldInlineSubViewOverlay`, and `WorldSideToolbarDockRails`).
 */
enum class HudOverlayPreviewIndicatorKind {
    SOUND_RADAR,
    INLINE_CAM_GFX,
    SIDE_TOOLBAR_DOCK_RAIL_LEFT,
    SIDE_TOOLBAR_DOCK_RAIL_RIGHT,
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
 * Computes lightweight preview indicators for active non-cluster overlays (`SoundRadarOverlay`,
 * `WorldInlineSubViewOverlay`, and `WorldSideToolbarDockRails`) strictly inside the projected
 * safe-area bounds.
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
    showSideToolbarDockRails: Boolean = true,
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
    )
    val safeLeft = previewSafeArea.left
    val safeTop = previewSafeArea.top
    val safeRight = previewSafeArea.right
    val safeBottom = previewSafeArea.bottom
    val safeWidth = previewSafeArea.width
    val safeHeight = previewSafeArea.height
    if (safeWidth <= 0f || safeHeight <= 0f) return emptyList()

    val applyOneHandedStacking = orientation == Hud2dLayoutOrientation.PORTRAIT && normalized.oneHandedMode.isActive
    val indicators = ArrayList<HudOverlayPreviewIndicator>(4)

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

    if (showSideToolbarDockRails && !applyOneHandedStacking) {
        val railW = minOf(3f.dpToPx(), safeWidth * 0.08f).coerceAtLeast(1f)
        val railMaxH = (safeHeight * 0.36f).coerceAtMost(safeHeight)
        val railH = (26f.dpToPx()).coerceIn(minOf(10f.dpToPx(), railMaxH), railMaxH)
        val railTop = (safeTop + (safeHeight - railH) * 0.5f).coerceIn(safeTop, (safeBottom - railH).coerceAtLeast(safeTop))
        indicators += HudOverlayPreviewIndicator(
            kind = HudOverlayPreviewIndicatorKind.SIDE_TOOLBAR_DOCK_RAIL_LEFT,
            left = safeLeft,
            top = railTop,
            width = railW,
            height = railH,
        )
        indicators += HudOverlayPreviewIndicator(
            kind = HudOverlayPreviewIndicatorKind.SIDE_TOOLBAR_DOCK_RAIL_RIGHT,
            left = (safeRight - railW).coerceAtLeast(safeLeft),
            top = railTop,
            width = railW,
            height = railH,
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
): List<HudOverlayPreviewBlock> {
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
    )
    val vpW = previewSafeArea.viewportWidthDp
    val vpH = previewSafeArea.viewportHeightDp
    val safeAreaDp = previewSafeArea.safeAreaDp
    val scaleX = canvasWidthPx / vpW
    val scaleY = canvasHeightPx / vpH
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
    val stackGap = 3f.dpToPx()
    val applyOneHandedStacking = orientation == Hud2dLayoutOrientation.PORTRAIT && normalized.oneHandedMode.isActive
    val normalizedToolbar = toolbarLayout.normalized()
    val leftRailButtons = if (applyOneHandedStacking) emptyList() else normalizedToolbar.buttonsFor(HudToolbarDockEdge.LEFT)
    val rightRailButtons = if (applyOneHandedStacking) emptyList() else normalizedToolbar.buttonsFor(HudToolbarDockEdge.RIGHT)
    val railBlocks = ArrayList<HudOverlayPreviewBlock>(2)
    var clusterInnerLeft = safeLeft
    var clusterInnerRight = safeRight
    if (leftRailButtons.isNotEmpty() || rightRailButtons.isNotEmpty()) {
        val railMaxW = (safeWidth * 0.18f).coerceAtMost(safeWidth * 0.28f)
        val railMinW = minOf(5f.dpToPx(), railMaxW)
        val railMaxH = (safeHeight * 0.56f).coerceAtMost(safeHeight)
        val railMinH = minOf(12f.dpToPx(), railMaxH)
        fun railSize(buttonCount: Int, mode: HudToolbarDisplayMode): Pair<Float, Float> {
            val baseW = if (mode == HudToolbarDisplayMode.ICONS_ONLY) 8f else 13f
            val w = (baseW.dpToPx() * normalized.sideToolbarScale).coerceIn(railMinW, railMaxW)
            val h = (buttonCount.coerceAtMost(6) * 7f.dpToPx() * normalized.sideToolbarScale).coerceIn(railMinH, railMaxH)
            return w to h
        }
        if (leftRailButtons.isNotEmpty()) {
            val (w, h) = railSize(leftRailButtons.size, normalizedToolbar.displayModeFor(HudToolbarDockEdge.LEFT))
            val top = (safeTop + (safeHeight - h) * 0.5f).coerceIn(safeTop, (safeBottom - h).coerceAtLeast(safeTop))
            railBlocks += HudOverlayPreviewBlock(
                clusterId = null,
                left = safeLeft,
                top = top,
                width = w,
                height = h,
                isCircular = false,
                toolbarDockEdge = HudToolbarDockEdge.LEFT,
            )
            clusterInnerLeft = (safeLeft + w + stackGap).coerceAtMost(safeRight)
        }
        if (rightRailButtons.isNotEmpty()) {
            val (w, h) = railSize(rightRailButtons.size, normalizedToolbar.displayModeFor(HudToolbarDockEdge.RIGHT))
            val top = (safeTop + (safeHeight - h) * 0.5f).coerceIn(safeTop, (safeBottom - h).coerceAtLeast(safeTop))
            val left = (safeRight - w).coerceAtLeast(safeLeft)
            railBlocks += HudOverlayPreviewBlock(
                clusterId = null,
                left = left,
                top = top,
                width = w,
                height = h,
                isCircular = false,
                toolbarDockEdge = HudToolbarDockEdge.RIGHT,
            )
            clusterInnerRight = (left - stackGap).coerceAtLeast(clusterInnerLeft)
        }
    }
    val clusterInnerWidth = (clusterInnerRight - clusterInnerLeft).coerceAtLeast(0f)

    val maxHalfW = ((clusterInnerWidth - stackGap * 3f) * 0.48f)
        .coerceAtLeast(minOf(6f.dpToPx(), clusterInnerWidth))
        .coerceAtMost(clusterInnerWidth)

    fun clusterSizePx(clusterId: Hud2dClusterId): Pair<Float, Float> = when (clusterId) {
        Hud2dClusterId.TOP_ESSENTIALS -> {
            val w = (34f.dpToPx() * normalized.topEssentialsScale)
                .coerceIn(minOf(14f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.22f).coerceAtMost(safeHeight)
            val h = (8f.dpToPx() * normalized.topEssentialsScale)
                .coerceIn(minOf(5f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.PERF_LAG -> {
            val w = (28f.dpToPx() * normalized.perfOverlayScale)
                .coerceIn(minOf(12f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.22f).coerceAtMost(safeHeight)
            val h = (9f.dpToPx() * normalized.perfOverlayScale)
                .coerceIn(minOf(5f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.MINIMAP -> {
            val w = (22f.dpToPx() * normalized.minimapScale)
                .coerceIn(minOf(12f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.42f).coerceAtMost(safeHeight)
            val h = (20f.dpToPx() * normalized.minimapScale)
                .coerceIn(minOf(10f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.CHAT_BAR -> {
            val w = (54f.dpToPx() * normalized.chatBarScale)
                .coerceIn(minOf(24f.dpToPx(), clusterInnerWidth), clusterInnerWidth)
            val hMax = (safeHeight * 0.22f).coerceAtMost(safeHeight)
            val h = (8f.dpToPx() * normalized.chatBarScale)
                .coerceIn(minOf(5f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.MOVEMENT_PAD -> {
            val sMax = minOf(maxHalfW, (safeHeight * 0.36f).coerceAtMost(safeHeight))
            val s = (18f.dpToPx() * normalized.movementPadScale)
                .coerceIn(minOf(10f.dpToPx(), sMax), sMax)
            s to s
        }

        Hud2dClusterId.ACTION_CLUSTER -> {
            val w = (24f.dpToPx() * normalized.actionClusterScale)
                .coerceIn(minOf(12f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.34f).coerceAtMost(safeHeight)
            val h = (16f.dpToPx() * normalized.actionClusterScale)
                .coerceIn(minOf(9f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.DESKTOP_CAMERA_HUD -> {
            val w = (24f.dpToPx() * normalized.desktopCameraHudScale)
                .coerceIn(minOf(12f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.24f).coerceAtMost(safeHeight)
            val h = (12f.dpToPx() * normalized.desktopCameraHudScale)
                .coerceIn(minOf(6f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.MACRO_STRIP -> {
            val w = (36f.dpToPx() * normalized.macroStripScale)
                .coerceIn(minOf(16f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.20f).coerceAtMost(safeHeight)
            val h = (7f.dpToPx() * normalized.macroStripScale)
                .coerceIn(minOf(4f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.VOICE_CAPTIONS -> {
            val w = (46f.dpToPx() * normalized.voiceCaptionsScale)
                .coerceIn(minOf(20f.dpToPx(), clusterInnerWidth), clusterInnerWidth)
            val hMax = (safeHeight * 0.22f).coerceAtMost(safeHeight)
            val h = (8f.dpToPx() * normalized.voiceCaptionsScale)
                .coerceIn(minOf(5f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.HOP_ITINERARY -> {
            val w = (30f.dpToPx() * normalized.hopItineraryScale)
                .coerceIn(minOf(14f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.20f).coerceAtMost(safeHeight)
            val h = (7f.dpToPx() * normalized.hopItineraryScale)
                .coerceIn(minOf(4f.dpToPx(), hMax), hMax)
            w to h
        }
    }

    fun projectRectToBlock(clusterId: Hud2dClusterId, rectDp: HudRect): HudOverlayPreviewBlock {
        // Remap solver x-coordinates into the rail-inset cluster band so
        // standard clusters clear active side toolbar rails (identity when
        // no rails are active).
        val xScale = if (safeWidth > 0f) clusterInnerWidth / safeWidth else 1f
        val left = (clusterInnerLeft + (rectDp.left * scaleX - safeLeft) * xScale)
            .coerceIn(clusterInnerLeft, clusterInnerRight)
        val top = (rectDp.top * scaleY).coerceIn(safeTop, safeBottom)
        val right = (clusterInnerLeft + (rectDp.right * scaleX - safeLeft) * xScale)
            .coerceIn(left, clusterInnerRight)
        val bottom = (rectDp.bottom * scaleY).coerceIn(top, safeBottom)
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
            val (wPx, hPx) = clusterSizePx(clusterId)
            val widthDp = (wPx / scaleX).coerceIn(0f, safeAreaDp.width)
            val heightDp = (hPx / scaleY).coerceIn(0f, safeAreaDp.height)
            specs += WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                clusterId = clusterId,
                widthDp = widthDp,
                heightDp = heightDp,
                customPosition = customPositions[clusterId],
            )
        }
        val solved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            clusters = specs,
            layoutSettings = normalized,
            thumbstickPlacement = thumbstickPlacement,
        )
        return railBlocks + specs.mapNotNull { spec ->
            solved[spec.clusterId]?.let { placement ->
                projectRectToBlock(spec.clusterId, placement.bounds)
            }
        }
    }

    val (_, chatH) = clusterSizePx(Hud2dClusterId.CHAT_BAR)
    val (moveSize, _) = clusterSizePx(Hud2dClusterId.MOVEMENT_PAD)
    val (actionW, _) = clusterSizePx(Hud2dClusterId.ACTION_CLUSTER)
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
        val (rawW, rawH) = clusterSizePx(clusterId)
        if (clusterId == Hud2dClusterId.TOP_ESSENTIALS) {
            val railWMax = maxHalfW.coerceAtMost(safeWidth)
            val railHMax = (safeHeight * 0.42f).coerceAtMost(safeHeight)
            val w = rawH.coerceIn(minOf(5f.dpToPx(), railWMax), railWMax)
            val h = rawW.coerceIn(minOf(14f.dpToPx(), railHMax), railHMax)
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
            val maxLeft = (safeRight - rawW).coerceAtLeast(safeLeft)
            val maxTop = (safeBottom - rawH).coerceAtLeast(safeTop)
            val stackedLeft = when (normalized.oneHandedMode) {
                OneHandedHudMode.RIGHT_THUMB -> maxLeft
                OneHandedHudMode.LEFT_THUMB -> safeLeft
                OneHandedHudMode.OFF -> safeLeft
            }
            val stackedTop = if (clusterId == Hud2dClusterId.MOVEMENT_PAD) {
                oneHandedMoveTop
            } else {
                val anchor = if (moveVisible) oneHandedMoveTop - stackGap else oneHandedBottomAnchor
                (anchor - rawH).coerceIn(safeTop, maxTop)
            }
            blocks += HudOverlayPreviewBlock(
                clusterId = clusterId,
                left = stackedLeft,
                top = stackedTop,
                width = rawW,
                height = rawH,
            )
        } else {
            val pos = WorldHudSlotLayout.defaultClusterPosition(
                clusterId = clusterId,
                thumbstickPlacement = thumbstickPlacement,
            ).clamped()
            val boundsDp = WorldHudSlotLayout.resolveClusterBounds(
                position = pos,
                clusterWidthDp = (rawW / scaleX).coerceIn(0f, safeAreaDp.width),
                clusterHeightDp = (rawH / scaleY).coerceIn(0f, safeAreaDp.height),
                safeArea = safeAreaDp,
            )
            blocks += projectRectToBlock(clusterId, boundsDp)
        }
    }
    return blocks
}

fun hud2dOrientationLabelRes(orientation: Hud2dLayoutOrientation): Int = when (orientation) {
    Hud2dLayoutOrientation.PORTRAIT -> ViewerResourceBridge.stringResByName("hud_layout_orientation_portrait", "Portrait")
    Hud2dLayoutOrientation.LANDSCAPE -> ViewerResourceBridge.stringResByName("hud_layout_orientation_landscape", "Landscape")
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
    val (resolvedViewportWidthDp, resolvedViewportHeightDp) = resolvePreviewViewportDp(
        orientation = previewOrientation,
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
    )
    val isDesktopViewport = isDesktopHudViewport(
        viewportWidthDp = resolvedViewportWidthDp.dp,
        viewportHeightDp = resolvedViewportHeightDp.dp,
    )
    val orientationLabel = stringResource(hud2dOrientationLabelRes(previewOrientation))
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
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 104.dp)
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
            )
            val safeAreaStroke = Stroke(
                width = 1.25.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
            )
            val indicatorStroke = Stroke(
                width = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f), 0f),
            )

            // Outer viewport frame
            drawHudOverlayFrame(
                cornerStyle = previewStyle.cornerStyle,
                path = shapePath,
                color = previewStyle.frameFillColor,
                topLeft = Offset.Zero,
                size = size,
                cornerSizePx = frameCornerPx,
            )

            // Padded safe-area guide projected from WorldHudSlotLayout.compute2dSafeArea
            drawHudOverlayFrame(
                cornerStyle = previewStyle.cornerStyle,
                path = shapePath,
                color = contentCs.primary.copy(alpha = 0.09f),
                topLeft = Offset(safeArea.left, safeArea.top),
                size = Size(safeArea.width, safeArea.height),
                cornerSizePx = safeAreaCornerPx,
            )
            drawHudOverlayFrame(
                cornerStyle = previewStyle.cornerStyle,
                path = shapePath,
                color = previewStyle.safeAreaBorderColor,
                topLeft = Offset(safeArea.left, safeArea.top),
                size = Size(safeArea.width, safeArea.height),
                cornerSizePx = safeAreaCornerPx,
                stroke = safeAreaStroke,
            )

            // Lightweight non-cluster overlay cues (Sound Radar, Inline CAM/GFX, Side Dock Rails)
            val previewIndicators = computeHudOverlayPreviewIndicators(
                settings = settings,
                visibility = visibility,
                orientation = previewOrientation,
                canvasWidthPx = size.width,
                canvasHeightPx = size.height,
                density = density,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
            )
            for (indicator in previewIndicators) {
                when (indicator.kind) {
                    HudOverlayPreviewIndicatorKind.SOUND_RADAR -> {
                        drawRoundRect(
                            color = contentCs.secondary.copy(alpha = 0.55f),
                            topLeft = Offset(indicator.left, indicator.top),
                            size = Size(indicator.width, indicator.height),
                            cornerRadius = CornerRadius(indicator.width * 0.5f, indicator.height * 0.5f),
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
                        )
                        drawHudOverlayFrame(
                            cornerStyle = previewStyle.cornerStyle,
                            path = shapePath,
                            color = contentCs.primary.copy(alpha = 0.65f),
                            topLeft = Offset(indicator.left, indicator.top),
                            size = Size(indicator.width, indicator.height),
                            cornerSizePx = blockCornerPx,
                            stroke = Stroke(width = 0.75.dp.toPx()),
                        )
                    }

                    HudOverlayPreviewIndicatorKind.SIDE_TOOLBAR_DOCK_RAIL_LEFT,
                    HudOverlayPreviewIndicatorKind.SIDE_TOOLBAR_DOCK_RAIL_RIGHT,
                    -> {
                        drawHudOverlayFrame(
                            cornerStyle = previewStyle.cornerStyle,
                            path = shapePath,
                            color = contentCs.outline.copy(alpha = 0.52f),
                            topLeft = Offset(indicator.left, indicator.top),
                            size = Size(indicator.width, indicator.height),
                            cornerSizePx = blockCornerPx,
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
            )
            for (block in previewBlocks) {
                val blockColor = when (block.clusterId) {
                    Hud2dClusterId.TOP_ESSENTIALS -> contentCs.primary.copy(alpha = 0.88f)

                    Hud2dClusterId.PERF_LAG -> contentCs.outline.copy(alpha = 0.72f)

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
                    drawRoundRect(
                        color = blockColor,
                        topLeft = Offset(block.left, block.top),
                        size = Size(block.width, block.height),
                        cornerRadius = CornerRadius(block.width * 0.5f, block.height * 0.5f),
                    )
                } else {
                    drawHudOverlayFrame(
                        cornerStyle = previewStyle.cornerStyle,
                        path = shapePath,
                        color = blockColor,
                        topLeft = Offset(block.left, block.top),
                        size = Size(block.width, block.height),
                        cornerSizePx = blockCornerPx,
                    )
                }
            }
        }
    }
}

fun oneHandedModeLabelRes(mode: OneHandedHudMode): Int = when (mode) {
    OneHandedHudMode.OFF -> ViewerResourceBridge.stringResByName("hud_layout_one_handed_off", "Off")
    OneHandedHudMode.LEFT_THUMB -> ViewerResourceBridge.stringResByName("hud_layout_one_handed_left", "Left Thumb")
    OneHandedHudMode.RIGHT_THUMB -> ViewerResourceBridge.stringResByName("hud_layout_one_handed_right", "Right Thumb")
}

private fun presetLabelRes(preset: HudOverlayPaddingPreset): Int = when (preset) {
    HudOverlayPaddingPreset.NONE -> ViewerResourceBridge.stringResByName("hud_layout_padding_preset_none", "None")
    HudOverlayPaddingPreset.COMPACT -> ViewerResourceBridge.stringResByName("hud_layout_padding_preset_compact", "Compact")
    HudOverlayPaddingPreset.COMFORTABLE -> ViewerResourceBridge.stringResByName("hud_layout_padding_preset_comfortable", "Comfortable")
    HudOverlayPaddingPreset.SAFE_INSET -> ViewerResourceBridge.stringResByName("hud_layout_padding_preset_safe_inset", "Safe Inset")
}
