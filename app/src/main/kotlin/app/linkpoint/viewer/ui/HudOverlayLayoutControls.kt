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
import app.linkpoint.viewer.R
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
internal fun resolveHud2dEditorCornerRadius(token: Dp, maxCap: Dp): Dp = token.coerceIn(0.dp, maxCap)

internal fun resolveHudOverlayCornerStyle(
    layout: LayoutPack,
    look: ResolvedLook,
): HudOverlayCornerStyle = when {
    layout.look.card == CardStyle.CHAMFER || look.look.card == CardStyle.CHAMFER -> HudOverlayCornerStyle.CHAMFER
    layout.collapsesToZeroCornerRadius -> HudOverlayCornerStyle.SHARP
    else -> HudOverlayCornerStyle.ROUNDED
}

internal data class HudOverlayLayoutPreviewStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val frameCornerDp: Dp,
    val safeAreaCornerDp: Dp,
    val blockCornerDp: Dp,
    val frameFillColor: Color,
    val safeAreaBorderColor: Color,
)

internal fun resolveHudOverlayLayoutPreviewStyle(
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

internal data class Hud2dClusterOutlineStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val outlineCornerDp: Dp,
)

internal fun resolveHud2dClusterOutlineStyle(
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

internal fun DrawScope.drawHudOverlayFrame(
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
                text = stringResource(R.string.hud_layout_panel_summary),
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
            modifier = Modifier.testTag("${tagPrefix}_preview"),
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.hud_layout_one_handed_label),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = cs.onSurface,
            )
            Text(
                text = stringResource(R.string.hud_layout_one_handed_summary),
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
                    text = stringResource(R.string.hud_layout_one_handed_custom_positions_paused),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.secondary,
                    modifier = Modifier.testTag("${tagPrefix}_one_handed_custom_positions_notice"),
                )
            }
        }

        ThemedLabeledSlider(
            label = stringResource(R.string.hud_layout_global_scale_label),
            summary = stringResource(R.string.hud_layout_global_scale_summary),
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
            text = stringResource(R.string.hud_layout_cluster_scales_label),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = cs.onSurface,
        )

        ClusterScaleSlider(
            label = stringResource(R.string.hud_layout_cluster_top_essentials_label),
            value = normalized.topEssentialsScale,
            onValueChange = onTopEssentialsScaleChange,
            testTag = "${tagPrefix}_top_essentials_scale_slider",
        )
        ClusterScaleSlider(
            label = stringResource(R.string.hud_layout_cluster_movement_pad_label),
            value = normalized.movementPadScale,
            onValueChange = onMovementPadScaleChange,
            testTag = "${tagPrefix}_movement_pad_scale_slider",
        )
        ClusterScaleSlider(
            label = stringResource(R.string.hud_layout_cluster_action_cluster_label),
            value = normalized.actionClusterScale,
            onValueChange = onActionClusterScaleChange,
            testTag = "${tagPrefix}_action_cluster_scale_slider",
        )
        ClusterScaleSlider(
            label = stringResource(R.string.hud_layout_cluster_chat_bar_label),
            value = normalized.chatBarScale,
            onValueChange = onChatBarScaleChange,
            testTag = "${tagPrefix}_chat_bar_scale_slider",
        )
        ClusterScaleSlider(
            label = stringResource(R.string.hud_layout_cluster_minimap_label),
            value = normalized.minimapScale,
            onValueChange = onMinimapScaleChange,
            testTag = "${tagPrefix}_minimap_scale_slider",
        )
        ClusterScaleSlider(
            label = stringResource(R.string.hud_layout_cluster_perf_overlay_label),
            value = normalized.perfOverlayScale,
            onValueChange = onPerfOverlayScaleChange,
            testTag = "${tagPrefix}_perf_overlay_scale_slider",
        )
        ClusterScaleSlider(
            label = stringResource(R.string.hud_layout_cluster_desktop_camera_hud_label),
            value = normalized.desktopCameraHudScale,
            onValueChange = onDesktopCameraHudScaleChange,
            testTag = "${tagPrefix}_desktop_camera_hud_scale_slider",
        )
        ClusterScaleSlider(
            label = stringResource(R.string.hud_layout_cluster_macro_strip_label),
            value = normalized.macroStripScale,
            onValueChange = onMacroStripScaleChange,
            testTag = "${tagPrefix}_macro_strip_scale_slider",
        )
        ClusterScaleSlider(
            label = stringResource(R.string.hud_layout_cluster_voice_captions_label),
            value = normalized.voiceCaptionsScale,
            onValueChange = onVoiceCaptionsScaleChange,
            testTag = "${tagPrefix}_voice_captions_scale_slider",
        )
        ClusterScaleSlider(
            label = stringResource(R.string.hud_layout_cluster_hop_itinerary_label),
            value = normalized.hopItineraryScale,
            onValueChange = onHopItineraryScaleChange,
            testTag = "${tagPrefix}_hop_itinerary_scale_slider",
        )
        ClusterScaleSlider(
            label = stringResource(R.string.hud_layout_cluster_sound_radar_label),
            value = normalized.soundRadarScale,
            onValueChange = onSoundRadarScaleChange,
            testTag = "${tagPrefix}_sound_radar_scale_slider",
        )
        ClusterScaleSlider(
            label = stringResource(R.string.hud_layout_cluster_side_toolbar_label),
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
                text = stringResource(R.string.hud_layout_padding_presets_label),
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
                        text = stringResource(R.string.hud_layout_padding_custom_badge),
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
            label = stringResource(R.string.hud_layout_padding_horizontal_label),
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
            label = stringResource(R.string.hud_layout_padding_top_label),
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
            label = stringResource(R.string.hud_layout_padding_bottom_label),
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
                    Text(stringResource(R.string.hud_layout_edit_2d_button))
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
                Text(stringResource(R.string.hud_layout_reset_button))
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
        ThemedSectionTitle(stringResource(R.string.hud_visibility_section_title))
        ThemedSwitchRow(
            title = stringResource(R.string.hud_visibility_top_bar_title),
            summary = stringResource(R.string.hud_visibility_top_bar_summary),
            checked = visibility.showTopEssentialsBar,
            onCheckedChange = onTopEssentialsBarVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_top_bar"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.hud_visibility_movement_pad_title),
            summary = stringResource(R.string.hud_visibility_movement_pad_summary),
            checked = visibility.showMovementPad,
            onCheckedChange = onMovementPadVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_movement_pad"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.hud_visibility_action_cluster_title),
            summary = stringResource(R.string.hud_visibility_action_cluster_summary),
            checked = visibility.showActionCluster,
            onCheckedChange = onActionClusterVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_action_cluster"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.hud_visibility_bottom_chat_bar_title),
            summary = stringResource(R.string.hud_visibility_bottom_chat_bar_summary),
            checked = visibility.showBottomChatBar,
            onCheckedChange = onBottomChatBarVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_bottom_chat_bar"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.hud_visibility_minimap_title),
            summary = stringResource(R.string.hud_visibility_minimap_summary),
            checked = visibility.showMiniMap,
            onCheckedChange = onMiniMapVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_minimap"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.hud_visibility_performance_title),
            summary = stringResource(R.string.hud_visibility_performance_summary),
            checked = visibility.showPerformanceOverlays,
            onCheckedChange = onPerformanceOverlaysVisibleChange,
            modifier = Modifier.testTag("${tagPrefix}_toggle_performance"),
        )
        if (onInlineCamGfxOverlayVisibleChange != null) {
            ThemedSwitchRow(
                title = stringResource(R.string.hud_visibility_inline_cam_gfx_title),
                summary = stringResource(R.string.hud_visibility_inline_cam_gfx_summary),
                checked = visibility.showInlineCamGfxOverlay,
                onCheckedChange = onInlineCamGfxOverlayVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_inline_cam_gfx"),
            )
        }
        if (onDesktopCameraHudVisibleChange != null) {
            ThemedSwitchRow(
                title = stringResource(R.string.hud_visibility_desktop_camera_hud_title),
                summary = stringResource(R.string.hud_visibility_desktop_camera_hud_summary),
                checked = visibility.showDesktopCameraHud,
                onCheckedChange = onDesktopCameraHudVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_desktop_camera_hud"),
            )
        }
        if (onMacroStripVisibleChange != null) {
            ThemedSwitchRow(
                title = stringResource(R.string.hud_visibility_macro_strip_title),
                summary = stringResource(R.string.hud_visibility_macro_strip_summary),
                checked = visibility.showMacroStrip,
                onCheckedChange = onMacroStripVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_macro_strip"),
            )
        }
        if (onVoiceCaptionsVisibleChange != null) {
            ThemedSwitchRow(
                title = stringResource(R.string.hud_visibility_voice_captions_title),
                summary = stringResource(R.string.hud_visibility_voice_captions_summary),
                checked = visibility.showVoiceCaptions,
                onCheckedChange = onVoiceCaptionsVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_voice_captions"),
            )
        }
        if (onHopItineraryVisibleChange != null) {
            ThemedSwitchRow(
                title = stringResource(R.string.hud_visibility_hop_itinerary_title),
                summary = stringResource(R.string.hud_visibility_hop_itinerary_summary),
                checked = visibility.showHopItinerary,
                onCheckedChange = onHopItineraryVisibleChange,
                modifier = Modifier.testTag("${tagPrefix}_toggle_hop_itinerary"),
            )
        }
        if (onSoundRadarVisibleChange != null) {
            ThemedSwitchRow(
                title = stringResource(R.string.hud_visibility_sound_radar_title),
                summary = stringResource(R.string.hud_visibility_sound_radar_summary),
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
                Text(stringResource(R.string.hud_visibility_show_all_button))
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

/**
 * Computed schematic block rectangle inside [HudOverlayLayoutPreview] in canvas pixel coordinates.
 */
internal data class HudOverlayPreviewBlock(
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
 * When [visibility] is `null`, all bounded 2D cockpit clusters are rendered.
 */
internal fun isPreviewClusterVisible(
    clusterId: Hud2dClusterId,
    visibility: HudClusterVisibilitySettings?,
): Boolean {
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
 * using [HudOverlayLayoutSettings.clusterPositionsFor], [WorldHudSlotLayout.defaultClusterPosition],
 * [HudClusterVisibilitySettings], [ThumbstickPlacement], and portrait-only one-handed stacking.
 *
 * When portrait one-handed mode is active, saved portrait custom positions are suspended so the
 * preview matches the live World HUD: `ACTION_CLUSTER` and `MOVEMENT_PAD` stack on the active
 * thumb edge, `TOP_ESSENTIALS` relocates inward of the thumb stack as the vertical utility rail,
 * and remaining clusters fall back to [WorldHudSlotLayout.defaultClusterPosition].
 *
 * All returned rectangles are clamped inside the padded safe-area guide even at maximum cluster
 * scale and edge padding.
 */
internal fun computeHudOverlayPreviewBlocks(
    settings: HudOverlayLayoutSettings,
    visibility: HudClusterVisibilitySettings?,
    thumbstickPlacement: ThumbstickPlacement,
    orientation: Hud2dLayoutOrientation,
    canvasWidthPx: Float,
    canvasHeightPx: Float,
    density: Float,
    toolbarLayout: HudToolbarLayoutSettings = HudToolbarLayoutSettings.DEFAULT,
): List<HudOverlayPreviewBlock> {
    if (!canvasWidthPx.isFinite() || !canvasHeightPx.isFinite() || canvasWidthPx <= 0f || canvasHeightPx <= 0f) {
        return emptyList()
    }
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    fun Float.dpToPx(): Float = this * safeDensity

    val normalized = settings.normalized()
    val normalizedToolbar = toolbarLayout.normalized()
    val padLeft = canvasWidthPx * normalized.horizontalPadding
    val padRight = canvasWidthPx * normalized.horizontalPadding
    val padTop = canvasHeightPx * normalized.topPadding
    val padBottom = canvasHeightPx * normalized.bottomPadding
    val safeWidth = (canvasWidthPx - padLeft - padRight).coerceAtLeast(12f.dpToPx())
    val safeHeight = (canvasHeightPx - padTop - padBottom).coerceAtLeast(12f.dpToPx())
    val innerGap = 3f.dpToPx()
    val innerLeft = padLeft + innerGap
    val innerTop = padTop + innerGap
    val innerRight = (padLeft + safeWidth - innerGap).coerceAtLeast(innerLeft)
    val innerBottom = (padTop + safeHeight - innerGap).coerceAtLeast(innerTop)
    val innerWidth = (innerRight - innerLeft).coerceAtLeast(0f)
    val innerHeight = (innerBottom - innerTop).coerceAtLeast(0f)

    val applyOneHandedStacking = orientation == Hud2dLayoutOrientation.PORTRAIT && normalized.oneHandedMode.isActive
    val leftRailButtons = if (applyOneHandedStacking) emptyList() else normalizedToolbar.buttonsFor(HudToolbarDockEdge.LEFT)
    val rightRailButtons = if (applyOneHandedStacking) emptyList() else normalizedToolbar.buttonsFor(HudToolbarDockEdge.RIGHT)
    val railBlocks = ArrayList<HudOverlayPreviewBlock>(2)
    var clusterInnerLeft = innerLeft
    var clusterInnerRight = innerRight
    if (leftRailButtons.isNotEmpty() || rightRailButtons.isNotEmpty()) {
        val railMaxW = (safeWidth * 0.18f).coerceAtMost(innerWidth * 0.28f)
        val railMinW = minOf(5f.dpToPx(), railMaxW)
        val railMaxH = (safeHeight * 0.56f).coerceAtMost(innerHeight)
        val railMinH = minOf(12f.dpToPx(), railMaxH)
        fun railSize(buttonCount: Int, mode: HudToolbarDisplayMode): Pair<Float, Float> {
            val baseW = if (mode == HudToolbarDisplayMode.ICONS_ONLY) 8f else 13f
            val w = (baseW.dpToPx() * normalized.sideToolbarScale).coerceIn(railMinW, railMaxW)
            val h = (buttonCount.coerceAtMost(6) * 7f.dpToPx() * normalized.sideToolbarScale).coerceIn(railMinH, railMaxH)
            return w to h
        }
        if (leftRailButtons.isNotEmpty()) {
            val (w, h) = railSize(leftRailButtons.size, normalizedToolbar.displayModeFor(HudToolbarDockEdge.LEFT))
            val top = (innerTop + (innerHeight - h) * 0.5f).coerceIn(innerTop, (innerBottom - h).coerceAtLeast(innerTop))
            railBlocks += HudOverlayPreviewBlock(
                clusterId = null,
                left = innerLeft,
                top = top,
                width = w,
                height = h,
                isCircular = false,
                toolbarDockEdge = HudToolbarDockEdge.LEFT,
            )
            clusterInnerLeft = (innerLeft + w + innerGap).coerceAtMost(innerRight)
        }
        if (rightRailButtons.isNotEmpty()) {
            val (w, h) = railSize(rightRailButtons.size, normalizedToolbar.displayModeFor(HudToolbarDockEdge.RIGHT))
            val top = (innerTop + (innerHeight - h) * 0.5f).coerceIn(innerTop, (innerBottom - h).coerceAtLeast(innerTop))
            val left = (innerRight - w).coerceAtLeast(innerLeft)
            railBlocks += HudOverlayPreviewBlock(
                clusterId = null,
                left = left,
                top = top,
                width = w,
                height = h,
                isCircular = false,
                toolbarDockEdge = HudToolbarDockEdge.RIGHT,
            )
            clusterInnerRight = (left - innerGap).coerceAtLeast(clusterInnerLeft)
        }
    }
    val clusterInnerWidth = (clusterInnerRight - clusterInnerLeft).coerceAtLeast(0f)

    val maxHalfW = if (railBlocks.isEmpty()) {
        ((safeWidth - innerGap * 3f) * 0.48f)
            .coerceAtLeast(6f.dpToPx())
            .coerceAtMost(innerWidth)
    } else {
        ((clusterInnerWidth - innerGap) * 0.48f)
            .coerceAtLeast(minOf(6f.dpToPx(), clusterInnerWidth))
            .coerceAtMost(clusterInnerWidth)
    }

    fun clusterSize(clusterId: Hud2dClusterId): Pair<Float, Float> = when (clusterId) {
        Hud2dClusterId.TOP_ESSENTIALS -> {
            val w = (34f.dpToPx() * normalized.topEssentialsScale)
                .coerceIn(minOf(14f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.22f).coerceAtMost(innerHeight)
            val h = (8f.dpToPx() * normalized.topEssentialsScale)
                .coerceIn(minOf(5f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.PERF_LAG -> {
            val w = (28f.dpToPx() * normalized.perfOverlayScale)
                .coerceIn(minOf(12f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.22f).coerceAtMost(innerHeight)
            val h = (9f.dpToPx() * normalized.perfOverlayScale)
                .coerceIn(minOf(5f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.MINIMAP -> {
            val w = (22f.dpToPx() * normalized.minimapScale)
                .coerceIn(minOf(12f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.42f).coerceAtMost(innerHeight)
            val h = (20f.dpToPx() * normalized.minimapScale)
                .coerceIn(minOf(10f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.CHAT_BAR -> {
            val w = (54f.dpToPx() * normalized.chatBarScale)
                .coerceIn(minOf(24f.dpToPx(), clusterInnerWidth), clusterInnerWidth)
            val hMax = (safeHeight * 0.22f).coerceAtMost(innerHeight)
            val h = (8f.dpToPx() * normalized.chatBarScale)
                .coerceIn(minOf(5f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.MOVEMENT_PAD -> {
            val sMax = minOf(maxHalfW, (safeHeight * 0.36f).coerceAtMost(innerHeight))
            val s = (18f.dpToPx() * normalized.movementPadScale)
                .coerceIn(minOf(10f.dpToPx(), sMax), sMax)
            s to s
        }

        Hud2dClusterId.ACTION_CLUSTER -> {
            val w = (24f.dpToPx() * normalized.actionClusterScale)
                .coerceIn(minOf(12f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.34f).coerceAtMost(innerHeight)
            val h = (16f.dpToPx() * normalized.actionClusterScale)
                .coerceIn(minOf(9f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.DESKTOP_CAMERA_HUD -> {
            val w = (24f.dpToPx() * normalized.desktopCameraHudScale)
                .coerceIn(minOf(12f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.24f).coerceAtMost(innerHeight)
            val h = (12f.dpToPx() * normalized.desktopCameraHudScale)
                .coerceIn(minOf(6f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.MACRO_STRIP -> {
            val w = (36f.dpToPx() * normalized.macroStripScale)
                .coerceIn(minOf(16f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.20f).coerceAtMost(innerHeight)
            val h = (7f.dpToPx() * normalized.macroStripScale)
                .coerceIn(minOf(4f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.VOICE_CAPTIONS -> {
            val w = (46f.dpToPx() * normalized.voiceCaptionsScale)
                .coerceIn(minOf(20f.dpToPx(), clusterInnerWidth), clusterInnerWidth)
            val hMax = (safeHeight * 0.22f).coerceAtMost(innerHeight)
            val h = (8f.dpToPx() * normalized.voiceCaptionsScale)
                .coerceIn(minOf(5f.dpToPx(), hMax), hMax)
            w to h
        }

        Hud2dClusterId.HOP_ITINERARY -> {
            val w = (30f.dpToPx() * normalized.hopItineraryScale)
                .coerceIn(minOf(14f.dpToPx(), maxHalfW), maxHalfW)
            val hMax = (safeHeight * 0.20f).coerceAtMost(innerHeight)
            val h = (7f.dpToPx() * normalized.hopItineraryScale)
                .coerceIn(minOf(4f.dpToPx(), hMax), hMax)
            w to h
        }
    }

    val customPositions = if (applyOneHandedStacking) emptyMap() else normalized.clusterPositionsFor(orientation)

    val (_, chatH) = clusterSize(Hud2dClusterId.CHAT_BAR)
    val (moveSize, _) = clusterSize(Hud2dClusterId.MOVEMENT_PAD)
    val (actionW, _) = clusterSize(Hud2dClusterId.ACTION_CLUSTER)
    val chatVisible = isPreviewClusterVisible(Hud2dClusterId.CHAT_BAR, visibility)
    val moveVisible = isPreviewClusterVisible(Hud2dClusterId.MOVEMENT_PAD, visibility)
    val actionVisible = isPreviewClusterVisible(Hud2dClusterId.ACTION_CLUSTER, visibility)
    val outerStackWidth = maxOf(if (moveVisible) moveSize else 0f, if (actionVisible) actionW else 0f)
    val oneHandedBottomAnchor = if (chatVisible) {
        (innerBottom - chatH - innerGap).coerceAtLeast(innerTop)
    } else {
        innerBottom
    }
    val oneHandedMoveTop = (oneHandedBottomAnchor - moveSize).coerceIn(
        innerTop,
        (innerBottom - moveSize).coerceAtLeast(innerTop),
    )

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

    val blocks = ArrayList<HudOverlayPreviewBlock>(renderOrder.size + railBlocks.size)
    blocks.addAll(railBlocks)
    for (clusterId in renderOrder) {
        if (!isPreviewClusterVisible(clusterId, visibility)) continue
        val (rawW, rawH) = clusterSize(clusterId)
        val (w, h) = if (applyOneHandedStacking && clusterId == Hud2dClusterId.TOP_ESSENTIALS) {
            val railWMax = maxHalfW.coerceAtMost(innerWidth)
            val railHMax = (safeHeight * 0.42f).coerceAtMost(innerHeight)
            val railW = rawH.coerceIn(minOf(5f.dpToPx(), railWMax), railWMax)
            val railH = rawW.coerceIn(minOf(14f.dpToPx(), railHMax), railHMax)
            railW to railH
        } else {
            rawW to rawH
        }
        val activeLeft = if (applyOneHandedStacking) innerLeft else clusterInnerLeft
        val activeRight = if (applyOneHandedStacking) innerRight else clusterInnerRight
        val maxLeft = (activeRight - w).coerceAtLeast(activeLeft)
        val maxTop = (innerBottom - h).coerceAtLeast(innerTop)
        val (left, top) = if (applyOneHandedStacking && clusterId == Hud2dClusterId.TOP_ESSENTIALS) {
            val stackGap = if (outerStackWidth > 0f) innerGap else 0f
            val railLeft = when (normalized.oneHandedMode) {
                OneHandedHudMode.RIGHT_THUMB -> (innerRight - outerStackWidth - stackGap - w).coerceIn(innerLeft, maxLeft)
                OneHandedHudMode.LEFT_THUMB -> (innerLeft + outerStackWidth + stackGap).coerceIn(innerLeft, maxLeft)
                OneHandedHudMode.OFF -> innerLeft
            }
            railLeft to (oneHandedBottomAnchor - h).coerceIn(innerTop, maxTop)
        } else if (applyOneHandedStacking && (clusterId == Hud2dClusterId.MOVEMENT_PAD || clusterId == Hud2dClusterId.ACTION_CLUSTER)) {
            val stackedLeft = when (normalized.oneHandedMode) {
                OneHandedHudMode.RIGHT_THUMB -> maxLeft
                OneHandedHudMode.LEFT_THUMB -> innerLeft
                OneHandedHudMode.OFF -> innerLeft
            }
            val stackedTop = if (clusterId == Hud2dClusterId.MOVEMENT_PAD) {
                oneHandedMoveTop
            } else {
                val anchor = if (moveVisible) oneHandedMoveTop - innerGap else oneHandedBottomAnchor
                (anchor - h).coerceIn(innerTop, maxTop)
            }
            stackedLeft to stackedTop
        } else {
            val pos = (
                customPositions[clusterId] ?: WorldHudSlotLayout.defaultClusterPosition(
                    clusterId = clusterId,
                    thumbstickPlacement = thumbstickPlacement,
                )
                ).clamped()
            val resolvedLeft = (activeLeft + pos.x * (maxLeft - activeLeft)).coerceIn(activeLeft, maxLeft)
            val resolvedTop = (innerTop + pos.y * (maxTop - innerTop)).coerceIn(innerTop, maxTop)
            resolvedLeft to resolvedTop
        }
        blocks += HudOverlayPreviewBlock(
            clusterId = clusterId,
            left = left,
            top = top,
            width = w,
            height = h,
        )
    }
    return blocks
}

internal fun hud2dOrientationLabelRes(orientation: Hud2dLayoutOrientation): Int = when (orientation) {
    Hud2dLayoutOrientation.PORTRAIT -> R.string.hud_layout_orientation_portrait
    Hud2dLayoutOrientation.LANDSCAPE -> R.string.hud_layout_orientation_landscape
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
    val orientationLabel = stringResource(hud2dOrientationLabelRes(previewOrientation))
    val visibleClusterCount = Hud2dClusterId.entries.count { isPreviewClusterVisible(it, visibility) }
    val previewCd = stringResource(
        R.string.hud_layout_preview_cd,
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
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 104.dp)
                .padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
        ) {
            val frameCornerPx = previewStyle.frameCornerDp.toPx()
            val safeAreaCornerPx = previewStyle.safeAreaCornerDp.toPx()
            val blockCornerPx = previewStyle.blockCornerDp.toPx()
            val padLeft = size.width * settings.horizontalPadding
            val padRight = size.width * settings.horizontalPadding
            val padTop = size.height * settings.topPadding
            val padBottom = size.height * settings.bottomPadding
            val safeWidth = (size.width - padLeft - padRight).coerceAtLeast(12.dp.toPx())
            val safeHeight = (size.height - padTop - padBottom).coerceAtLeast(12.dp.toPx())
            val safeAreaStroke = Stroke(
                width = 1.25.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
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

            // Padded safe-area guide
            drawHudOverlayFrame(
                cornerStyle = previewStyle.cornerStyle,
                path = shapePath,
                color = cs.primary.copy(alpha = 0.09f),
                topLeft = Offset(padLeft, padTop),
                size = Size(safeWidth, safeHeight),
                cornerSizePx = safeAreaCornerPx,
            )
            drawHudOverlayFrame(
                cornerStyle = previewStyle.cornerStyle,
                path = shapePath,
                color = previewStyle.safeAreaBorderColor,
                topLeft = Offset(padLeft, padTop),
                size = Size(safeWidth, safeHeight),
                cornerSizePx = safeAreaCornerPx,
                stroke = safeAreaStroke,
            )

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
            )
            for (block in previewBlocks) {
                val blockColor = when (block.clusterId) {
                    Hud2dClusterId.TOP_ESSENTIALS -> cs.primary.copy(alpha = 0.88f)

                    Hud2dClusterId.PERF_LAG -> cs.outline.copy(alpha = 0.72f)

                    Hud2dClusterId.MINIMAP -> cs.tertiary.copy(alpha = 0.85f)

                    Hud2dClusterId.CHAT_BAR -> cs.secondary.copy(alpha = 0.88f)

                    Hud2dClusterId.MOVEMENT_PAD -> cs.primary.copy(alpha = 0.72f)

                    Hud2dClusterId.ACTION_CLUSTER -> cs.tertiary.copy(alpha = 0.72f)

                    Hud2dClusterId.DESKTOP_CAMERA_HUD -> cs.secondary.copy(alpha = 0.72f)

                    Hud2dClusterId.MACRO_STRIP -> cs.secondary.copy(alpha = 0.78f)

                    Hud2dClusterId.VOICE_CAPTIONS -> cs.primary.copy(alpha = 0.78f)

                    Hud2dClusterId.HOP_ITINERARY -> cs.tertiary.copy(alpha = 0.78f)

                    null -> if (block.toolbarDockEdge == HudToolbarDockEdge.RIGHT) {
                        cs.tertiary.copy(alpha = 0.68f)
                    } else {
                        cs.primary.copy(alpha = 0.68f)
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

internal fun oneHandedModeLabelRes(mode: OneHandedHudMode): Int = when (mode) {
    OneHandedHudMode.OFF -> R.string.hud_layout_one_handed_off
    OneHandedHudMode.LEFT_THUMB -> R.string.hud_layout_one_handed_left
    OneHandedHudMode.RIGHT_THUMB -> R.string.hud_layout_one_handed_right
}

private fun presetLabelRes(preset: HudOverlayPaddingPreset): Int = when (preset) {
    HudOverlayPaddingPreset.NONE -> R.string.hud_layout_padding_preset_none
    HudOverlayPaddingPreset.COMPACT -> R.string.hud_layout_padding_preset_compact
    HudOverlayPaddingPreset.COMFORTABLE -> R.string.hud_layout_padding_preset_comfortable
    HudOverlayPaddingPreset.SAFE_INSET -> R.string.hud_layout_padding_preset_safe_inset
}
