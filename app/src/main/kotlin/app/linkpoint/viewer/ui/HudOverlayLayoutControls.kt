package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.HudClusterVisibilitySettings
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudOverlayPaddingPreset
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import kotlin.math.roundToInt

private const val SCALE_STEP = 0.05f
private const val PADDING_STEP = 0.02f
private const val SCALE_SLIDER_STEPS = 24 // 0.50..1.75 in 0.05 (5%) increments
private const val CLUSTER_SCALE_SLIDER_STEPS = 12 // 0.75..1.40 in 0.05 (5%) increments
private const val PADDING_SLIDER_STEPS = 14 // 0.00..0.30 in 0.02 (2%) increments

/**
 * Reusable global 3D HUD scaling slider, per-cluster 2D HUD scale sliders, edge-padding preset
 * chips, per-edge padding sliders, and live viewport schematic preview shared by
 * [QuickPrefsDrawer] and Settings.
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
    onTopEssentialsScaleChange: (Float) -> Unit = {},
    onMovementPadScaleChange: (Float) -> Unit = {},
    onActionClusterScaleChange: (Float) -> Unit = {},
    onChatBarScaleChange: (Float) -> Unit = {},
    onMinimapScaleChange: (Float) -> Unit = {},
    onPerfOverlayScaleChange: (Float) -> Unit = {},
    tagPrefix: String = "hud_layout",
    showSummary: Boolean = false,
    visibility: HudClusterVisibilitySettings? = null,
    onTopEssentialsBarVisibleChange: ((Boolean) -> Unit)? = null,
    onMovementPadVisibleChange: ((Boolean) -> Unit)? = null,
    onActionClusterVisibleChange: ((Boolean) -> Unit)? = null,
    onBottomChatBarVisibleChange: ((Boolean) -> Unit)? = null,
    onMiniMapVisibleChange: ((Boolean) -> Unit)? = null,
    onPerformanceOverlaysVisibleChange: ((Boolean) -> Unit)? = null,
    onShowAllClusters: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val normalized = settings.normalized()
    val activePreset = normalized.matchingPreset()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_controls"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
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
            modifier = Modifier.testTag("${tagPrefix}_preview"),
        )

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
                Surface(
                    shape = LocalLinkpointLook.current.badgeShape,
                    color = cs.secondaryContainer,
                    contentColor = cs.onSecondaryContainer,
                    modifier = Modifier.testTag("${tagPrefix}_padding_custom_badge"),
                ) {
                    Text(
                        text = stringResource(R.string.hud_layout_padding_custom_badge),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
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
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_visibility_section"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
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
                    imageVector = Icons.Filled.Visibility,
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
 * Compact schematic preview illustrating how per-cluster 2D HUD scales and horizontal/top/bottom
 * edge padding reposition and resize all six 2D cockpit clusters inside the viewport.
 */
@Composable
private fun HudOverlayLayoutPreview(
    settings: HudOverlayLayoutSettings,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val previewCd = stringResource(
        R.string.hud_layout_preview_cd,
        settings.globalScalePercent,
        settings.horizontalPaddingPercent,
        settings.topPaddingPercent,
        settings.bottomPaddingPercent,
    )

    Surface(
        shape = look.cardShape,
        color = cs.surfaceContainerLowest,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.7f)),
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = previewCd },
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(104.dp)
                .padding(8.dp),
        ) {
            val frameRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
            val padLeft = size.width * settings.horizontalPadding
            val padRight = size.width * settings.horizontalPadding
            val padTop = size.height * settings.topPadding
            val padBottom = size.height * settings.bottomPadding
            val safeWidth = (size.width - padLeft - padRight).coerceAtLeast(12.dp.toPx())
            val safeHeight = (size.height - padTop - padBottom).coerceAtLeast(12.dp.toPx())

            // Outer viewport frame
            drawRoundRect(
                color = cs.surfaceContainerLow,
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = frameRadius,
            )

            // Padded safe-area guide
            drawRoundRect(
                color = cs.primary.copy(alpha = 0.09f),
                topLeft = Offset(padLeft, padTop),
                size = Size(safeWidth, safeHeight),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
            )
            drawRoundRect(
                color = cs.primary.copy(alpha = 0.65f),
                topLeft = Offset(padLeft, padTop),
                size = Size(safeWidth, safeHeight),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                style = Stroke(
                    width = 1.25.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
                ),
            )

            // Per-cluster 2D HUD schematic blocks inside the safe area
            val blockRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            val innerGap = 3.dp.toPx()
            val maxHalfW = ((safeWidth - innerGap * 3f) * 0.48f).coerceAtLeast(6.dp.toPx())

            // 1. Top Essentials Bar (top-left)
            val topEssentialsW = (34.dp.toPx() * settings.topEssentialsScale).coerceIn(14.dp.toPx(), maxHalfW)
            val topEssentialsH = (8.dp.toPx() * settings.topEssentialsScale).coerceIn(5.dp.toPx(), safeHeight * 0.22f)
            drawRoundRect(
                color = cs.primary.copy(alpha = 0.88f),
                topLeft = Offset(padLeft + innerGap, padTop + innerGap),
                size = Size(topEssentialsW, topEssentialsH),
                cornerRadius = blockRadius,
            )

            // 2. Performance & Lag Overlay (below top-left essentials)
            val perfW = (28.dp.toPx() * settings.perfOverlayScale).coerceIn(12.dp.toPx(), maxHalfW)
            val perfH = (9.dp.toPx() * settings.perfOverlayScale).coerceIn(5.dp.toPx(), safeHeight * 0.22f)
            drawRoundRect(
                color = cs.outline.copy(alpha = 0.72f),
                topLeft = Offset(padLeft + innerGap, padTop + innerGap * 2f + topEssentialsH),
                size = Size(perfW, perfH),
                cornerRadius = blockRadius,
            )

            // 3. Minimap Overlay (top-right)
            val minimapW = (22.dp.toPx() * settings.minimapScale).coerceIn(12.dp.toPx(), maxHalfW)
            val minimapH = (20.dp.toPx() * settings.minimapScale).coerceIn(10.dp.toPx(), safeHeight * 0.42f)
            drawRoundRect(
                color = cs.tertiary.copy(alpha = 0.85f),
                topLeft = Offset(padLeft + safeWidth - innerGap - minimapW, padTop + innerGap),
                size = Size(minimapW, minimapH),
                cornerRadius = blockRadius,
            )

            // 4. Bottom Chat Bar (bottom-center)
            val chatW = (54.dp.toPx() * settings.chatBarScale)
                .coerceIn(24.dp.toPx(), (safeWidth - innerGap * 2f).coerceAtLeast(12.dp.toPx()))
            val chatH = (8.dp.toPx() * settings.chatBarScale).coerceIn(5.dp.toPx(), safeHeight * 0.22f)
            val chatTop = padTop + safeHeight - innerGap - chatH
            drawRoundRect(
                color = cs.secondary.copy(alpha = 0.88f),
                topLeft = Offset(padLeft + (safeWidth - chatW) * 0.5f, chatTop),
                size = Size(chatW, chatH),
                cornerRadius = blockRadius,
            )

            // 5. Movement Pad / Joystick (bottom-left above chat bar)
            val moveSize = (18.dp.toPx() * settings.movementPadScale).coerceIn(10.dp.toPx(), minOf(maxHalfW, safeHeight * 0.36f))
            drawRoundRect(
                color = cs.primary.copy(alpha = 0.72f),
                topLeft = Offset(padLeft + innerGap, (chatTop - innerGap - moveSize).coerceAtLeast(padTop + innerGap)),
                size = Size(moveSize, moveSize),
                cornerRadius = CornerRadius(moveSize * 0.5f, moveSize * 0.5f),
            )

            // 6. Action Cluster (bottom-right above chat bar)
            val actionW = (24.dp.toPx() * settings.actionClusterScale).coerceIn(12.dp.toPx(), maxHalfW)
            val actionH = (16.dp.toPx() * settings.actionClusterScale).coerceIn(9.dp.toPx(), safeHeight * 0.34f)
            drawRoundRect(
                color = cs.tertiary.copy(alpha = 0.72f),
                topLeft = Offset(
                    padLeft + safeWidth - innerGap - actionW,
                    (chatTop - innerGap - actionH).coerceAtLeast(padTop + innerGap),
                ),
                size = Size(actionW, actionH),
                cornerRadius = blockRadius,
            )
        }
    }
}

private fun presetLabelRes(preset: HudOverlayPaddingPreset): Int = when (preset) {
    HudOverlayPaddingPreset.NONE -> R.string.hud_layout_padding_preset_none
    HudOverlayPaddingPreset.COMPACT -> R.string.hud_layout_padding_preset_compact
    HudOverlayPaddingPreset.COMFORTABLE -> R.string.hud_layout_padding_preset_comfortable
    HudOverlayPaddingPreset.SAFE_INSET -> R.string.hud_layout_padding_preset_safe_inset
}
