package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudClusterVisibilitySettings
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudOverlayPaddingPreset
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
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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

internal data class Hud2dSnapGridStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val outerCornerDp: Dp,
    val activeCellCornerDp: Dp,
)

internal fun resolveHud2dSnapGridStyle(
    layout: LayoutPack,
    look: ResolvedLook,
): Hud2dSnapGridStyle = when (val cornerStyle = resolveHudOverlayCornerStyle(layout, look)) {
    HudOverlayCornerStyle.CHAMFER -> Hud2dSnapGridStyle(
        cornerStyle = cornerStyle,
        outerCornerDp = layout.cornerMedium.coerceAtLeast(8.dp),
        activeCellCornerDp = layout.cornerSmall.coerceAtLeast(4.dp),
    )

    HudOverlayCornerStyle.SHARP -> Hud2dSnapGridStyle(
        cornerStyle = cornerStyle,
        outerCornerDp = 0.dp,
        activeCellCornerDp = 0.dp,
    )

    HudOverlayCornerStyle.ROUNDED -> Hud2dSnapGridStyle(
        cornerStyle = cornerStyle,
        outerCornerDp = resolveHud2dEditorCornerRadius(layout.cornerMedium, 12.dp),
        activeCellCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 6.dp),
    )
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
    tagPrefix: String = "hud_layout",
    showSummary: Boolean = false,
    visibility: HudClusterVisibilitySettings? = null,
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
                    imageVector = Icons.Filled.RestartAlt,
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
    val clusterId: Hud2dClusterId,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val isCircular: Boolean = clusterId == Hud2dClusterId.MOVEMENT_PAD,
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
): List<HudOverlayPreviewBlock> {
    if (!canvasWidthPx.isFinite() || !canvasHeightPx.isFinite() || canvasWidthPx <= 0f || canvasHeightPx <= 0f) {
        return emptyList()
    }
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    fun Float.dpToPx(): Float = this * safeDensity

    val normalized = settings.normalized()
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

    val maxHalfW = ((safeWidth - innerGap * 3f) * 0.48f)
        .coerceAtLeast(6f.dpToPx())
        .coerceAtMost(innerWidth)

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
                .coerceIn(minOf(24f.dpToPx(), innerWidth), innerWidth)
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
                .coerceIn(minOf(20f.dpToPx(), innerWidth), innerWidth)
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

    val customPositions = normalized.clusterPositionsFor(orientation)
    val applyOneHandedStacking = orientation == Hud2dLayoutOrientation.PORTRAIT &&
        normalized.oneHandedMode.isActive &&
        customPositions.isEmpty()

    val (_, chatH) = clusterSize(Hud2dClusterId.CHAT_BAR)
    val (moveSize, _) = clusterSize(Hud2dClusterId.MOVEMENT_PAD)
    val chatVisible = isPreviewClusterVisible(Hud2dClusterId.CHAT_BAR, visibility)
    val moveVisible = isPreviewClusterVisible(Hud2dClusterId.MOVEMENT_PAD, visibility)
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

    val blocks = ArrayList<HudOverlayPreviewBlock>(renderOrder.size)
    for (clusterId in renderOrder) {
        if (!isPreviewClusterVisible(clusterId, visibility)) continue
        val (w, h) = clusterSize(clusterId)
        val maxLeft = (innerRight - w).coerceAtLeast(innerLeft)
        val maxTop = (innerBottom - h).coerceAtLeast(innerTop)
        val (left, top) = if (
            applyOneHandedStacking &&
            (clusterId == Hud2dClusterId.MOVEMENT_PAD || clusterId == Hud2dClusterId.ACTION_CLUSTER)
        ) {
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
            val resolvedLeft = (innerLeft + pos.x * (maxLeft - innerLeft)).coerceIn(innerLeft, maxLeft)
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
                .height(104.dp)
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

/**
 * Live drag preview state surfaced to [Hud2dSnapGridOverlay] so the active snap cell and crosshair
 * highlight dynamically while the user drags a 2D HUD cluster.
 */
internal data class Hud2dActiveDragGuide(
    val clusterId: Hud2dClusterId,
    val snappedPosition: Hud2dClusterPosition,
    val clusterWidthDp: Float = 0f,
    val clusterHeightDp: Float = 0f,
    val previewBounds: HudRect? = null,
    val wasDeflected: Boolean = false,
    val rawBounds: HudRect? = null,
)

/**
 * Resolved snap guide footprint and crosshair anchor in dp coordinates for [Hud2dSnapGridOverlay].
 */
internal data class Hud2dSnapGuideGeometry(
    val highlightBoundsDp: HudRect,
    val crosshairXDp: Float,
    val crosshairYDp: Float,
    val wasDeflected: Boolean = false,
    val rawBoundsDp: HudRect? = null,
)

/**
 * Computes the active highlight rectangle and crosshair coordinates for [Hud2dSnapGridOverlay]
 * from [Hud2dActiveDragGuide.previewBounds] (or [WorldHudSlotLayout.resolveClusterBounds] when
 * cluster dimensions are supplied), falling back to cell-grid projection only when neither
 * preview bounds nor cluster dimensions are provided.
 */
internal fun resolveHud2dSnapGuideGeometry(
    activeDragGuide: Hud2dActiveDragGuide,
    safeAreaDp: HudRect,
    gridColumns: Int = HudOverlayLayoutSettings.DEFAULT_GRID_COLUMNS,
    gridRows: Int = HudOverlayLayoutSettings.DEFAULT_GRID_ROWS,
): Hud2dSnapGuideGeometry {
    val rawBounds = activeDragGuide.previewBounds
        ?: if (
            activeDragGuide.clusterWidthDp.isFinite() &&
            activeDragGuide.clusterHeightDp.isFinite() &&
            activeDragGuide.clusterWidthDp > 0f &&
            activeDragGuide.clusterHeightDp > 0f
        ) {
            WorldHudSlotLayout.resolveClusterBounds(
                position = activeDragGuide.snappedPosition,
                clusterWidthDp = activeDragGuide.clusterWidthDp,
                clusterHeightDp = activeDragGuide.clusterHeightDp,
                safeArea = safeAreaDp,
            )
        } else {
            null
        }

    val clampedRawPointerBounds = activeDragGuide.rawBounds
        ?.takeIf { it.width > 0f && it.height > 0f }
        ?.let { raw ->
            val clampedLeft = raw.left.coerceIn(safeAreaDp.left, safeAreaDp.right)
            val clampedTop = raw.top.coerceIn(safeAreaDp.top, safeAreaDp.bottom)
            HudRect(
                left = clampedLeft,
                top = clampedTop,
                right = raw.right.coerceIn(clampedLeft, safeAreaDp.right),
                bottom = raw.bottom.coerceIn(clampedTop, safeAreaDp.bottom),
            )
        }

    if (rawBounds != null && rawBounds.width > 0f && rawBounds.height > 0f) {
        val clampedLeft = rawBounds.left.coerceIn(safeAreaDp.left, safeAreaDp.right)
        val clampedTop = rawBounds.top.coerceIn(safeAreaDp.top, safeAreaDp.bottom)
        val clampedRight = rawBounds.right.coerceIn(clampedLeft, safeAreaDp.right)
        val clampedBottom = rawBounds.bottom.coerceIn(clampedTop, safeAreaDp.bottom)
        val targetBounds = HudRect(
            left = clampedLeft,
            top = clampedTop,
            right = clampedRight,
            bottom = clampedBottom,
        )
        return Hud2dSnapGuideGeometry(
            highlightBoundsDp = targetBounds,
            crosshairXDp = targetBounds.left,
            crosshairYDp = targetBounds.top,
            wasDeflected = activeDragGuide.wasDeflected,
            rawBoundsDp = clampedRawPointerBounds,
        )
    }

    val safeCols = gridColumns.coerceAtLeast(1)
    val safeRows = gridRows.coerceAtLeast(1)
    val snap = activeDragGuide.snappedPosition.clamped()
    val snapX = safeAreaDp.left + safeAreaDp.width * snap.x
    val snapY = safeAreaDp.top + safeAreaDp.height * snap.y
    val cellW = safeAreaDp.width / safeCols.toFloat()
    val cellH = safeAreaDp.height / safeRows.toFloat()
    val highlightLeft = (snapX - cellW * 0.5f).coerceIn(
        safeAreaDp.left,
        (safeAreaDp.right - cellW).coerceAtLeast(safeAreaDp.left),
    )
    val highlightTop = (snapY - cellH * 0.5f).coerceIn(
        safeAreaDp.top,
        (safeAreaDp.bottom - cellH).coerceAtLeast(safeAreaDp.top),
    )
    return Hud2dSnapGuideGeometry(
        highlightBoundsDp = HudRect(
            left = highlightLeft,
            top = highlightTop,
            right = (highlightLeft + cellW).coerceAtMost(safeAreaDp.right),
            bottom = (highlightTop + cellH).coerceAtMost(safeAreaDp.bottom),
        ),
        crosshairXDp = snapX,
        crosshairYDp = snapY,
        wasDeflected = activeDragGuide.wasDeflected,
        rawBoundsDp = clampedRawPointerBounds,
    )
}

/** Returns the localized human-readable label resource for each 2D HUD cluster. */
internal fun hud2dClusterLabelRes(clusterId: Hud2dClusterId): Int = when (clusterId) {
    Hud2dClusterId.TOP_ESSENTIALS -> R.string.hud_layout_cluster_top_essentials
    Hud2dClusterId.MOVEMENT_PAD -> R.string.hud_layout_cluster_movement_pad
    Hud2dClusterId.ACTION_CLUSTER -> R.string.hud_layout_cluster_action_cluster
    Hud2dClusterId.CHAT_BAR -> R.string.hud_layout_cluster_chat_bar
    Hud2dClusterId.MINIMAP -> R.string.hud_layout_cluster_minimap
    Hud2dClusterId.PERF_LAG -> R.string.hud_layout_cluster_perf_lag
    Hud2dClusterId.DESKTOP_CAMERA_HUD -> R.string.hud_layout_cluster_desktop_camera_hud
    Hud2dClusterId.MACRO_STRIP -> R.string.hud_layout_cluster_macro_strip
    Hud2dClusterId.VOICE_CAPTIONS -> R.string.hud_layout_cluster_voice_captions
    Hud2dClusterId.HOP_ITINERARY -> R.string.hud_layout_cluster_hop_itinerary
}

internal const val HUD_2D_SNAP_GRID_HALO_ALPHA: Float = 0.94f

/** Resolved dual-layer foreground and halo colors for [Hud2dSnapGridOverlay]. */
internal data class Hud2dSnapGridContrastColors(
    val outerGuide: Color,
    val outerGuideHalo: Color,
    val gridLine: Color,
    val gridLineHalo: Color,
    val cornerTick: Color,
    val cornerTickHalo: Color,
    val activeSnap: Color,
    val activeSnapHalo: Color,
    val activeCellFill: Color,
    val deflectedSnap: Color = activeSnap,
    val deflectedSnapHalo: Color = activeSnapHalo,
    val deflectedCellFill: Color = activeCellFill,
)

internal fun isHud2dDragOverlappingBanner(
    activeDragGuide: Hud2dActiveDragGuide?,
    bannerBoundsDp: HudRect?,
): Boolean {
    if (activeDragGuide == null || bannerBoundsDp == null) return false
    if (bannerBoundsDp.width <= 0f || bannerBoundsDp.height <= 0f) return false
    return activeDragGuide.previewBounds?.overlaps(bannerBoundsDp) == true ||
        activeDragGuide.rawBounds?.overlaps(bannerBoundsDp) == true
}

/**
 * Top-center priority banner shown while 2D HUD layout edit mode is active.
 * Exposes >= 48dp Reset Layout and Done buttons with deterministic Back dismissal, and dims
 * slightly without displacing clusters whenever an active drag overlaps its bounds.
 */
@Composable
internal fun Hud2dLayoutEditBanner(
    hasCustomPositions: Boolean,
    onResetLayout: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.DEFAULT,
    dimmedForDragOverlap: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val announceText = stringResource(R.string.hud_layout_edit_2d_banner_announce)
    val orientationLabel = stringResource(hud2dOrientationLabelRes(orientation))
    ThemedHudSurface(
        accentColor = cs.primary,
        modifier = modifier
            .widthIn(max = 380.dp)
            .graphicsLayer {
                alpha = if (dimmedForDragOverlap) HUD_2D_EDIT_BANNER_DRAG_OVERLAP_ALPHA else 1f
            }
            .linkpointPoliteStatus(announceText)
            .testTag("world_hud_2d_edit_bar"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(cs.primary, look.badgeShape),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.hud_layout_edit_2d_banner_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.hud_layout_edit_2d_banner_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing, Alignment.End),
            ) {
                ThemedButton(
                    onClick = onResetLayout,
                    enabled = hasCustomPositions,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_hud_2d_edit_reset"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(
                        text = stringResource(R.string.hud_layout_edit_2d_reset_button, orientationLabel),
                        color = if (hasCustomPositions) cs.onSurface else cs.onSurfaceVariant,
                    )
                }
                ThemedButton(
                    onClick = onDone,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer,
                    ),
                    contentPadding = LocalLinkpointDensity.current.rowContentPadding,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_hud_2d_edit_done"),
                    variant = ThemedButtonVariant.TONAL,
                ) {
                    Text(
                        text = stringResource(R.string.world_world_ao_done),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/**
 * Compact placeholder shown inside any of the ten 2D HUD clusters (the six primary clusters:
 * Top Essentials, Movement Pad, Action Cluster, Chat Bar, Minimap, and Performance & Lag; plus
 * the four promoted secondary overlays: Desktop Camera HUD, Macro Strip, Voice Captions, and
 * Hop Itinerary) only while 2D HUD layout edit mode is active and the underlying overlay is
 * currently hidden, so users can still drag and snap all eligible clusters onto the grid.
 */
@Composable
internal fun Hud2dClusterPlaceholder(
    clusterId: Hud2dClusterId,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(hud2dClusterLabelRes(clusterId))
    ThemedHudSurface(
        modifier = modifier.testTag("world_hud_2d_placeholder_${clusterId.key}"),
    ) {
        Text(
            text = stringResource(R.string.hud_layout_cluster_hidden_placeholder, label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
        )
    }
}

/**
 * Positions one of the ten 2D HUD clusters either at its default [BoxScope.align] slot (when no
 * custom position is stored and 2D edit mode is off) or at its safe-area clamped normalized grid
 * coordinates. During 2D edit mode, attaches a >= 48dp drag handle with live snap preview and
 * TalkBack nudge actions without intercepting normal touches when edit mode is inactive.
 */
@Composable
internal fun BoxScope.Hud2dClusterSlotBox(
    clusterId: Hud2dClusterId,
    editMode: Boolean,
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    layoutSettings: HudOverlayLayoutSettings,
    thumbstickPlacement: ThumbstickPlacement,
    protectedTopEndBounds: HudRect?,
    defaultAlignment: Alignment,
    modifier: Modifier = Modifier,
    defaultModeModifier: Modifier = Modifier,
    trailingDrawerClearanceDp: Dp = 0.dp,
    imeBottomInsetDp: Dp = 0.dp,
    resolvedBoundsOverride: HudRect? = null,
    resolvedSnappedPositionOverride: Hud2dClusterPosition? = null,
    dragPreviewContext: WorldHudSlotLayout.Hud2dDragPreviewContext? = null,
    suspendCustomPositions: Boolean = false,
    layoutOrientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
    ),
    onContentSizeMeasured: ((widthDp: Float, heightDp: Float) -> Unit)? = null,
    onCommitPosition: (Hud2dClusterId, Hud2dClusterPosition) -> Unit,
    onResetClusterPosition: (Hud2dClusterId) -> Unit,
    onDragGuideChange: (Hud2dActiveDragGuide?) -> Unit,
    content: @Composable () -> Unit,
) {
    val customPosition = layoutSettings.clusterPositionFor(clusterId, layoutOrientation)
    val useGridPositioning = !suspendCustomPositions && (editMode || customPosition != null)
    val density = LocalDensity.current
    val latestOnContentSizeMeasured by rememberUpdatedState(onContentSizeMeasured)

    if (!useGridPositioning) {
        Box(
            modifier = Modifier
                .align(defaultAlignment)
                .widthIn(max = viewportWidthDp)
                .then(defaultModeModifier).then(modifier)
                .onSizeChanged { size ->
                    latestOnContentSizeMeasured?.invoke(
                        with(density) { size.width.toDp().value },
                        with(density) { size.height.toDp().value },
                    )
                }
                .testTag("world_hud_2d_cluster_${clusterId.key}"),
        ) {
            content()
        }
        return
    }

    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val outlineStyle = remember(layout, look) { resolveHud2dClusterOutlineStyle(layout, look) }
    val outlinePath = remember { Path() }
    var measuredWidthPx by remember(clusterId) { mutableIntStateOf(0) }
    var measuredHeightPx by remember(clusterId) { mutableIntStateOf(0) }

    val safeArea = remember(
        viewportWidthDp,
        viewportHeightDp,
        layoutSettings,
        trailingDrawerClearanceDp,
        imeBottomInsetDp,
    ) {
        WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = viewportWidthDp.value,
            viewportHeightDp = viewportHeightDp.value,
            layoutSettings = layoutSettings,
            trailingDrawerClearanceDp = trailingDrawerClearanceDp.value,
            imeBottomInsetDp = imeBottomInsetDp.value,
        )
    }
    val effectivePos = customPosition ?: WorldHudSlotLayout.defaultClusterPosition(
        clusterId = clusterId,
        thumbstickPlacement = thumbstickPlacement,
    )
    val measuredWidthDp = with(density) { measuredWidthPx.toDp().value }.coerceAtLeast(48f)
    val measuredHeightDp = with(density) { measuredHeightPx.toDp().value }.coerceAtLeast(48f)
    val resolvedBounds = resolvedBoundsOverride ?: remember(
        effectivePos,
        measuredWidthDp,
        measuredHeightDp,
        safeArea,
        protectedTopEndBounds,
    ) {
        WorldHudSlotLayout.resolveClusterBounds(
            position = effectivePos,
            clusterWidthDp = measuredWidthDp,
            clusterHeightDp = measuredHeightDp,
            safeArea = safeArea,
            protectedTopEndBounds = protectedTopEndBounds,
        )
    }

    var isDragging by remember(clusterId) { mutableStateOf(false) }
    var dragOffsetXDp by remember(clusterId) { mutableFloatStateOf(resolvedBounds.left) }
    var dragOffsetYDp by remember(clusterId) { mutableFloatStateOf(resolvedBounds.top) }

    val latestResolvedBounds by rememberUpdatedState(resolvedBounds)
    val latestSafeArea by rememberUpdatedState(safeArea)
    val latestProtectedTopEndBounds by rememberUpdatedState(protectedTopEndBounds)
    val latestDragPreviewContext by rememberUpdatedState(dragPreviewContext)
    val latestWidthDp by rememberUpdatedState(measuredWidthDp)
    val latestHeightDp by rememberUpdatedState(measuredHeightDp)
    val latestOnCommit by rememberUpdatedState(onCommitPosition)
    val latestOnDragGuide by rememberUpdatedState(onDragGuideChange)

    val resolvedSnappedPos = resolvedSnappedPositionOverride ?: remember(
        resolvedBounds,
        measuredWidthDp,
        measuredHeightDp,
        safeArea,
    ) {
        WorldHudSlotLayout.normalizedPositionFromOffset(
            topLeftXDp = resolvedBounds.left,
            topLeftYDp = resolvedBounds.top,
            clusterWidthDp = resolvedBounds.width.takeIf { it > 0f } ?: measuredWidthDp,
            clusterHeightDp = resolvedBounds.height.takeIf { it > 0f } ?: measuredHeightDp,
            safeArea = safeArea,
            snapToGrid = true,
        )
    }
    val latestResolvedSnappedPos by rememberUpdatedState(resolvedSnappedPos)

    val displayXDp = if (isDragging) {
        dragOffsetXDp.coerceIn(
            safeArea.left,
            (safeArea.right - measuredWidthDp).coerceAtLeast(safeArea.left),
        )
    } else {
        resolvedBounds.left
    }
    val displayYDp = if (isDragging) {
        dragOffsetYDp.coerceIn(
            safeArea.top,
            (safeArea.bottom - measuredHeightDp).coerceAtLeast(safeArea.top),
        )
    } else {
        resolvedBounds.top
    }

    val outlineColor = if (isDragging) cs.tertiary else cs.primary.copy(alpha = 0.72f)
    val clusterLabel = stringResource(hud2dClusterLabelRes(clusterId))
    val (gridCol, gridRow) = resolvedSnappedPos.cellIndices()

    val actualContentWidthDp = if (measuredWidthPx > 0) {
        with(density) { measuredWidthPx.toDp().value }
    } else {
        resolvedBounds.width.coerceAtLeast(48f)
    }
    val clusterCenterXDp = displayXDp + actualContentWidthDp * 0.5f
    val safeAreaCenterXDp = safeArea.left + safeArea.width * 0.5f
    val isRightHalf = clusterCenterXDp > safeAreaCenterXDp
    // Solver coordinates are physical viewport coordinates, including in RTL locales.
    val handleAlignment = if (isRightHalf) AbsoluteAlignment.TopRight else AbsoluteAlignment.TopLeft
    val clusterRightDp = (displayXDp + actualContentWidthDp).coerceAtMost(safeArea.right)
    val maxHandleWidthDp = if (isRightHalf) {
        (clusterRightDp - safeArea.left).coerceAtMost(safeArea.width).coerceAtLeast(48f)
    } else {
        (safeArea.right - displayXDp).coerceAtMost(safeArea.width).coerceAtLeast(48f)
    }

    Box(
        modifier = Modifier
            .align(AbsoluteAlignment.TopLeft)
            .absoluteOffset {
                IntOffset(
                    x = (displayXDp * density.density).roundToInt(),
                    y = (displayYDp * density.density).roundToInt(),
                )
            }
            .testTag("world_hud_2d_cluster_${clusterId.key}"),
    ) {
        Box(
            modifier = modifier
                .onSizeChanged { size ->
                    measuredWidthPx = size.width
                    measuredHeightPx = size.height
                    latestOnContentSizeMeasured?.invoke(
                        with(density) { size.width.toDp().value },
                        with(density) { size.height.toDp().value },
                    )
                }
                .then(
                    if (editMode) {
                        Modifier.drawBehind {
                            val outlineStroke = Stroke(
                                width = if (isDragging) 2.dp.toPx() else 1.25.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f),
                            )
                            drawHudOverlayFrame(
                                cornerStyle = outlineStyle.cornerStyle,
                                path = outlinePath,
                                color = outlineColor,
                                topLeft = Offset.Zero,
                                size = size,
                                cornerSizePx = outlineStyle.outlineCornerDp.toPx(),
                                stroke = outlineStroke,
                            )
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            content()
        }
        if (editMode) {
            fun resolveCandidatePreview(
                candidate: Hud2dClusterPosition,
            ): WorldHudSlotLayout.Hud2dDragPreviewResult {
                val context = latestDragPreviewContext
                if (context != null) {
                    return WorldHudSlotLayout.resolveDragPreview(
                        clusterId = clusterId,
                        candidatePosition = candidate,
                        clusterWidthDp = latestWidthDp,
                        clusterHeightDp = latestHeightDp,
                        context = context,
                    )
                }
                val unprotectedRaw = WorldHudSlotLayout.resolveClusterBounds(
                    position = candidate,
                    clusterWidthDp = latestWidthDp,
                    clusterHeightDp = latestHeightDp,
                    safeArea = latestSafeArea,
                    protectedTopEndBounds = null,
                )
                val resolvedRect = WorldHudSlotLayout.resolveClusterBounds(
                    position = candidate,
                    clusterWidthDp = latestWidthDp,
                    clusterHeightDp = latestHeightDp,
                    safeArea = latestSafeArea,
                    protectedTopEndBounds = latestProtectedTopEndBounds,
                )
                val resolvedSnapped = WorldHudSlotLayout.normalizedPositionFromOffset(
                    topLeftXDp = resolvedRect.left,
                    topLeftYDp = resolvedRect.top,
                    clusterWidthDp = resolvedRect.width,
                    clusterHeightDp = resolvedRect.height,
                    safeArea = latestSafeArea,
                    snapToGrid = true,
                )
                val wasDeflected =
                    kotlin.math.abs(resolvedRect.left - unprotectedRaw.left) > 0.5f ||
                        kotlin.math.abs(resolvedRect.top - unprotectedRaw.top) > 0.5f
                return WorldHudSlotLayout.Hud2dDragPreviewResult(
                    placement = WorldHudSlotLayout.Hud2dResolvedClusterPlacement(
                        clusterId = clusterId,
                        bounds = resolvedRect,
                        snappedPosition = resolvedSnapped,
                        isCustom = true,
                    ),
                    wasDeflected = wasDeflected,
                    rawBounds = unprotectedRaw,
                )
            }
            val handleCd = stringResource(R.string.hud_layout_edit_2d_handle_cd, clusterLabel, gridCol, gridRow)
            val dragSurfaceSemantics = Modifier.semantics { contentDescription = handleCd }
            val dragModifier = Modifier.pointerInput(clusterId, density) {
                data class PreviewInputs(
                    val candidate: Hud2dClusterPosition,
                    val context: WorldHudSlotLayout.Hud2dDragPreviewContext?,
                    val widthDp: Float,
                    val heightDp: Float,
                    val safeArea: HudRect,
                    val protectedTopEndBounds: HudRect?,
                )

                fun previewInputs(candidate: Hud2dClusterPosition): PreviewInputs = PreviewInputs(
                    candidate = candidate,
                    context = latestDragPreviewContext,
                    widthDp = latestWidthDp,
                    heightDp = latestHeightDp,
                    safeArea = latestSafeArea,
                    protectedTopEndBounds = latestProtectedTopEndBounds,
                )

                var lastInputs: PreviewInputs? = null
                detectDragGestures(
                    onDragStart = {
                        isDragging = true
                        dragOffsetXDp = latestResolvedBounds.left
                        dragOffsetYDp = latestResolvedBounds.top
                        val candidate = WorldHudSlotLayout.normalizedPositionFromOffset(
                            topLeftXDp = dragOffsetXDp,
                            topLeftYDp = dragOffsetYDp,
                            clusterWidthDp = latestWidthDp,
                            clusterHeightDp = latestHeightDp,
                            safeArea = latestSafeArea,
                            snapToGrid = true,
                        )
                        val preview = resolveCandidatePreview(candidate)
                        lastInputs = previewInputs(candidate)
                        latestOnDragGuide(
                            Hud2dActiveDragGuide(
                                clusterId = clusterId,
                                snappedPosition = preview.placement.snappedPosition,
                                clusterWidthDp = latestWidthDp,
                                clusterHeightDp = latestHeightDp,
                                previewBounds = preview.placement.bounds,
                                wasDeflected = preview.wasDeflected,
                                rawBounds = preview.rawBounds,
                            ),
                        )
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        dragOffsetXDp += dragAmount.x / density.density
                        dragOffsetYDp += dragAmount.y / density.density
                        val candidate = WorldHudSlotLayout.normalizedPositionFromOffset(
                            topLeftXDp = dragOffsetXDp,
                            topLeftYDp = dragOffsetYDp,
                            clusterWidthDp = latestWidthDp,
                            clusterHeightDp = latestHeightDp,
                            safeArea = latestSafeArea,
                            snapToGrid = true,
                        )
                        val inputs = previewInputs(candidate)
                        if (inputs != lastInputs) {
                            val preview = resolveCandidatePreview(candidate)
                            lastInputs = inputs
                            latestOnDragGuide(
                                Hud2dActiveDragGuide(
                                    clusterId = clusterId,
                                    snappedPosition = preview.placement.snappedPosition,
                                    clusterWidthDp = latestWidthDp,
                                    clusterHeightDp = latestHeightDp,
                                    previewBounds = preview.placement.bounds,
                                    wasDeflected = preview.wasDeflected,
                                    rawBounds = preview.rawBounds,
                                ),
                            )
                        }
                    },
                    onDragEnd = {
                        val candidate = WorldHudSlotLayout.normalizedPositionFromOffset(
                            topLeftXDp = dragOffsetXDp,
                            topLeftYDp = dragOffsetYDp,
                            clusterWidthDp = latestWidthDp,
                            clusterHeightDp = latestHeightDp,
                            safeArea = latestSafeArea,
                            snapToGrid = true,
                        )
                        // Obstacles and measured geometry can change even within the same grid cell.
                        val preview = resolveCandidatePreview(candidate)
                        lastInputs = null
                        isDragging = false
                        latestOnDragGuide(null)
                        latestOnCommit(clusterId, preview.placement.snappedPosition)
                    },
                    onDragCancel = {
                        lastInputs = null
                        isDragging = false
                        latestOnDragGuide(null)
                    },
                )
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .then(dragSurfaceSemantics)
                    .consumeAllPointerEvents()
                    .then(dragModifier)
                    .testTag("world_hud_2d_drag_surface_${clusterId.key}"),
            )

            val nudgeLeftLabel = stringResource(R.string.hud_layout_edit_2d_nudge_left, clusterLabel)
            val nudgeRightLabel = stringResource(R.string.hud_layout_edit_2d_nudge_right, clusterLabel)
            val nudgeUpLabel = stringResource(R.string.hud_layout_edit_2d_nudge_up, clusterLabel)
            val nudgeDownLabel = stringResource(R.string.hud_layout_edit_2d_nudge_down, clusterLabel)
            val resetClusterLabel = stringResource(R.string.hud_layout_edit_2d_reset_cluster, clusterLabel)

            Box(
                modifier = Modifier.matchParentSize(),
                contentAlignment = handleAlignment,
            ) {
                ThemedHudSurface(
                    accentColor = if (isDragging) cs.tertiary else cs.primary,
                    modifier = Modifier
                        .wrapContentSize(align = handleAlignment, unbounded = true)
                        .widthIn(min = 48.dp, max = maxHandleWidthDp.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = handleCd
                            customActions = listOf(
                                CustomAccessibilityAction(nudgeLeftLabel) {
                                    val candidate = latestResolvedSnappedPos.nudged(dxCells = -1, dyCells = 0)
                                    val resolved = if (latestDragPreviewContext != null) {
                                        resolveCandidatePreview(candidate).placement.snappedPosition
                                    } else {
                                        candidate
                                    }
                                    latestOnCommit(clusterId, resolved)
                                    true
                                },
                                CustomAccessibilityAction(nudgeRightLabel) {
                                    val candidate = latestResolvedSnappedPos.nudged(dxCells = 1, dyCells = 0)
                                    val resolved = if (latestDragPreviewContext != null) {
                                        resolveCandidatePreview(candidate).placement.snappedPosition
                                    } else {
                                        candidate
                                    }
                                    latestOnCommit(clusterId, resolved)
                                    true
                                },
                                CustomAccessibilityAction(nudgeUpLabel) {
                                    val candidate = latestResolvedSnappedPos.nudged(dxCells = 0, dyCells = -1)
                                    val resolved = if (latestDragPreviewContext != null) {
                                        resolveCandidatePreview(candidate).placement.snappedPosition
                                    } else {
                                        candidate
                                    }
                                    latestOnCommit(clusterId, resolved)
                                    true
                                },
                                CustomAccessibilityAction(nudgeDownLabel) {
                                    val candidate = latestResolvedSnappedPos.nudged(dxCells = 0, dyCells = 1)
                                    val resolved = if (latestDragPreviewContext != null) {
                                        resolveCandidatePreview(candidate).placement.snappedPosition
                                    } else {
                                        candidate
                                    }
                                    latestOnCommit(clusterId, resolved)
                                    true
                                },
                                CustomAccessibilityAction(resetClusterLabel) {
                                    onResetClusterPosition(clusterId)
                                    true
                                },
                            )
                        }
                        .linkpointDpadCapture(
                            onCapturedKeyEvent = { event ->
                                if (event.type != KeyEventType.KeyDown) {
                                    false
                                } else {
                                    val nudgeDelta = when (event.key) {
                                        Key.DirectionLeft -> -1 to 0
                                        Key.DirectionRight -> 1 to 0
                                        Key.DirectionUp -> 0 to -1
                                        Key.DirectionDown -> 0 to 1
                                        else -> null
                                    }
                                    if (nudgeDelta != null) {
                                        val candidate = latestResolvedSnappedPos.nudged(
                                            dxCells = nudgeDelta.first,
                                            dyCells = nudgeDelta.second,
                                        )
                                        val resolved = if (latestDragPreviewContext != null) {
                                            resolveCandidatePreview(candidate).placement.snappedPosition
                                        } else {
                                            candidate
                                        }
                                        latestOnCommit(clusterId, resolved)
                                        true
                                    } else {
                                        false
                                    }
                                }
                            },
                        )
                        .consumeAllPointerEvents()
                        .then(dragModifier)
                        .testTag("world_hud_2d_drag_handle_${clusterId.key}"),
                ) {
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DragIndicator,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = clusterLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            text = "$gridCol,$gridRow",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                            modifier = Modifier.testTag("world_hud_2d_drag_handle_coords_${clusterId.key}"),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Snapshots custom 2D HUD cluster positions, resets them to defaults, and presents an
 * accessibility-aware Undo snackbar that restores the prior cluster positions while
 * preserving scale and padding settings.
 */
internal fun resetHud2dClusterPositionsWithUndo(
    host: ViewerHost,
    ctx: Context,
    scope: CoroutineScope,
    snackbarHost: SnackbarHostState?,
    orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
) {
    val previousPositions = host.hudOverlayLayoutSettings.value.clusterPositionsFor(orientation).toMap()
    if (previousPositions.isEmpty()) return
    host.resetHud2dClusterPositions(orientation)
    if (snackbarHost == null) return
    val orientationLabel = ctx.getString(hud2dOrientationLabelRes(orientation))
    val msg = ctx.getString(R.string.hud_layout_edit_2d_reset_undo, orientationLabel)
    val undoLabel = ctx.getString(R.string.shell_undo_action)
    scope.launch {
        val _ = showUndoSnackbar(snackbarHost, msg, undoLabel) {
            host.updateHudOverlayLayoutSettings { it.withClusterPositions(previousPositions, orientation) }
        }
    }
}

/**
 * Snapshots all [HudOverlayLayoutSettings] fields, resets them to defaults, and presents an
 * accessibility-aware Undo snackbar that restores the full prior snapshot.
 */
internal fun resetHudOverlayLayoutSettingsWithUndo(
    host: ViewerHost,
    ctx: Context,
    scope: CoroutineScope,
    snackbarHost: SnackbarHostState?,
) {
    val previousLayout = host.hudOverlayLayoutSettings.value
    if (previousLayout.isDefault) return
    host.resetHudOverlayLayoutSettings()
    if (snackbarHost == null) return
    val msg = ctx.getString(R.string.hud_layout_reset_undo)
    val undoLabel = ctx.getString(R.string.shell_undo_action)
    scope.launch {
        val _ = showUndoSnackbar(snackbarHost, msg, undoLabel) {
            host.updateHudOverlayLayoutSettings { previousLayout }
        }
    }
}
