package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudDisabledOverlaySurface
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.stepPrecisionSliderValue
import kotlin.math.roundToInt

/** Maps normalized brush strength (`0.05..1.0`) to simulator `ModifyLand` `seconds` (`0.05..2.0`). */
internal fun terrainStrengthToSeconds(strengthFraction: Float): Float {
    val clamped = strengthFraction.coerceIn(0.05f, 1.0f)
    return (0.05f + (clamped - 0.05f) / 0.95f * 1.95f).coerceIn(0.05f, 2.0f)
}

/** Brush size presets (`Small = 0`, `Medium = 1`, `Large = 2`) with matching radius defaults. */
internal fun terrainBrushSizeDefaultRadius(brushSize: Int): Float = when (brushSize.coerceIn(0, 2)) {
    0 -> 2.0f
    1 -> 4.0f
    else -> 8.0f
}

internal fun TerraformAction.sculptIcon(): ImageVector = when (this) {
    TerraformAction.RAISE -> LinkpointIcons.Nav.ChevronUp
    TerraformAction.LOWER -> LinkpointIcons.Nav.ChevronDown
    TerraformAction.FLATTEN -> LinkpointIcons.System.SlidersHorizontal
    TerraformAction.SMOOTH -> LinkpointIcons.System.EffectsSparkle
    TerraformAction.NOISE -> LinkpointIcons.System.WeatherRain
    TerraformAction.REVERT -> LinkpointIcons.Nav.History
}

/**
 * Compact floating dark translucent status pill at the top of `WorldScreen` while
 * [ActiveWorldTool.TERRAIN_SCULPT] is active.
 */
@Composable
internal fun TerrainSculptTopStatusPill(
    elevationMeters: Float?,
    lockedHeightMeters: Float?,
    stylusPressure: Float?,
    strengthFraction: Float,
    canTerraform: Boolean,
    regionBlocksTerraform: Boolean,
    isConnected: Boolean,
    undoFeedback: String?,
    onUndo: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val densitySpacing = LocalLinkpointDensity.current
    val effectiveElevation = lockedHeightMeters ?: elevationMeters
    val elevationLabel = if (effectiveElevation != null && effectiveElevation.isFinite()) {
        stringResource(
            R.string.world_terrain_sculpt_elevation_z,
            LocaleFormatters.formatDecimal(effectiveElevation, decimals = 1),
        )
    } else {
        stringResource(R.string.world_terrain_sculpt_elevation_unknown)
    }
    val blockedText = when {
        regionBlocksTerraform -> stringResource(R.string.world_terrain_sculpt_blocked_region)
        !canTerraform -> stringResource(R.string.world_terrain_sculpt_blocked_parcel)
        else -> null
    }
    val undoCd = stringResource(R.string.world_terrain_sculpt_undo_cd)
    val closeCd = stringResource(R.string.world_terrain_sculpt_close_cd)
    val pressureFraction = (stylusPressure ?: strengthFraction).coerceIn(0.05f, 1.0f)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(densitySpacing.microSpacing),
        modifier = modifier.testTag("terrain_sculpt_top_pill_container"),
    ) {
        val titleRow: @Composable (Modifier) -> Unit = { titleModifier ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densitySpacing.compactSpacing),
                modifier = titleModifier,
            ) {
                Icon(
                    imageVector = if (blockedText != null) LinkpointIcons.System.Locked else LinkpointIcons.World.BuildTools,
                    contentDescription = null,
                    tint = if (blockedText != null) cs.error else cs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.world_terrain_sculpt_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val statusOrTelemetryPill: @Composable (Modifier) -> Unit = { pillModifier ->
            if (blockedText != null) {
                val blockedBg = cs.hudOverlaySurface(look, cs.errorContainer)
                val blockedBorder = cs.hudOverlayBorderColor(
                    look = look,
                    baseColor = cs.error,
                    surfaceBackground = blockedBg,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = blockedBg,
                    contentColor = cs.onErrorContainer,
                    border = look.borderStroke(
                        color = blockedBorder,
                        width = look.hudOverlayBorderWidth,
                    ),
                    modifier = pillModifier
                        .linkpointPoliteStatus(mergeDescendants = true)
                        .testTag("terrain_sculpt_blocked_status"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(
                            horizontal = densitySpacing.itemSpacing,
                            vertical = densitySpacing.microSpacing,
                        ),
                    ) {
                        Text(
                            text = blockedText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onErrorContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                val telemetryBg = cs.hudOverlaySurface(look, cs.surfaceContainerLowest)
                val telemetryBorder = cs.hudOverlayBorderColor(
                    look = look,
                    baseColor = cs.outlineVariant,
                    surfaceBackground = telemetryBg,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = telemetryBg,
                    border = look.borderStroke(
                        color = telemetryBorder,
                        width = look.hudOverlayBorderWidth,
                    ),
                    modifier = pillModifier.testTag("terrain_sculpt_telemetry_pill"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densitySpacing.compactSpacing),
                        modifier = Modifier.padding(
                            horizontal = densitySpacing.itemSpacing,
                            vertical = densitySpacing.microSpacing,
                        ),
                    ) {
                        Text(
                            text = elevationLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (lockedHeightMeters != null) lp.warn else cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(12.dp)
                                .background(cs.outlineVariant),
                        )
                        StylusPressureBars(
                            fraction = pressureFraction,
                            active = stylusPressure != null,
                        )
                    }
                }
            }
        }
        val actionControls: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densitySpacing.microSpacing),
            ) {
                val undoEnabled = canTerraform && isConnected
                val undoBg = if (undoEnabled) {
                    cs.hudOverlaySurface(look, cs.surfaceContainerHigh)
                } else {
                    cs.hudDisabledOverlaySurface(look)
                }
                val undoBorder = cs.hudOverlayBorderColor(
                    look = look,
                    baseColor = cs.outlineVariant,
                    surfaceBackground = undoBg,
                )
                val undoInteractionSource = remember { MutableInteractionSource() }
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.buttonShape,
                    containerColor = undoBg,
                    border = look.borderStroke(
                        color = undoBorder,
                        width = look.hudOverlayBorderWidth,
                        enforceContrast = undoEnabled,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(look.buttonShape)
                        .linkpointFocusRingIndicator(
                            interactionSource = undoInteractionSource,
                            shape = look.buttonShape,
                        )
                        .audioClickable(
                            interactionSource = undoInteractionSource,
                            indication = LocalIndication.current,
                            enabled = undoEnabled,
                            role = Role.Button,
                            onClick = onUndo,
                        )
                        .semantics { contentDescription = undoCd }
                        .testTag("terrain_sculpt_undo_button"),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = densitySpacing.itemSpacing),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(densitySpacing.microSpacing),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Undo,
                                contentDescription = null,
                                tint = if (undoEnabled) cs.primary else cs.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.world_terrain_sculpt_undo),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (undoEnabled) cs.onSurface else cs.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                val closeInteractionSource = remember { MutableInteractionSource() }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(look.buttonShape)
                        .linkpointFocusRingIndicator(
                            interactionSource = closeInteractionSource,
                            shape = look.buttonShape,
                        )
                        .audioClickable(
                            interactionSource = closeInteractionSource,
                            indication = LocalIndication.current,
                            role = Role.Button,
                            // activeTool's transition owns DRAWER_CLOSE, so don't add a second cue.
                            sound = null,
                            onClick = onClose,
                        )
                        .semantics { contentDescription = closeCd }
                        .testTag("terrain_sculpt_close_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compactTwoRow = rememberShouldUseCompactHeaderLayout(
                containerWidth = maxWidth,
                minExpandedWidth = 400.dp,
            )
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                containerColor = cs.hudOverlaySurface(look),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("terrain_sculpt_top_pill"),
            ) {
                if (compactTwoRow) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(densitySpacing.microSpacing),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = densitySpacing.itemSpacing,
                                vertical = densitySpacing.compactSpacing,
                            ),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(densitySpacing.compactSpacing),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            titleRow(Modifier.weight(1f))
                            actionControls()
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            statusOrTelemetryPill(
                                if (blockedText != null) Modifier.fillMaxWidth() else Modifier,
                            )
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densitySpacing.compactSpacing),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = densitySpacing.itemSpacing, vertical = densitySpacing.microSpacing),
                    ) {
                        titleRow(Modifier.weight(1f, fill = false))
                        if (blockedText != null) {
                            statusOrTelemetryPill(Modifier.weight(1f))
                        } else {
                            statusOrTelemetryPill(Modifier)
                            Spacer(Modifier.weight(1f))
                        }
                        actionControls()
                    }
                }
            }
        }

        if (!undoFeedback.isNullOrBlank()) {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.badgeShape,
                modifier = Modifier
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("terrain_sculpt_feedback_pill"),
            ) {
                Text(
                    text = undoFeedback,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurface,
                    modifier = Modifier.padding(
                        horizontal = densitySpacing.itemSpacing,
                        vertical = densitySpacing.microSpacing,
                    ),
                )
            }
        }
    }
}

@Composable
private fun StylusPressureBars(
    fraction: Float,
    active: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densitySpacing = LocalLinkpointDensity.current
    val litBars = (fraction * 4f).roundToInt().coerceIn(1, 4)
    val heights = listOf(6.dp, 8.dp, 12.dp, 10.dp)
    val activeColor = if (active) cs.primary else cs.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(densitySpacing.microSpacing),
        modifier = Modifier
            .height(12.dp)
            .testTag("terrain_sculpt_pressure_bars"),
    ) {
        heights.forEachIndexed { idx, barHeight ->
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(barHeight)
                    .clip(look.statusDotShape)
                    .background(if (idx < litBars) activeColor else cs.outlineVariant),
            )
        }
    }
}

/**
 * Slim bottom docked brush bar for [ActiveWorldTool.TERRAIN_SCULPT] matching the approved
 * Stitch Terrain Sculpt Studio mockup.
 */
@Composable
internal fun TerrainSculptDockedPanel(
    action: TerraformAction,
    brushSize: Int,
    radiusMeters: Float,
    strengthFraction: Float,
    cameraMode: Boolean,
    sampleMode: Boolean,
    lockedHeightMeters: Float?,
    canTerraform: Boolean,
    regionBlocksTerraform: Boolean,
    onSelectAction: (TerraformAction) -> Unit,
    onSelectBrushSize: (Int) -> Unit,
    onRadiusChange: (Float) -> Unit,
    onStrengthChange: (Float) -> Unit,
    onCameraModeChange: (Boolean) -> Unit,
    onToggleSampleMode: () -> Unit,
    onClearLockedHeight: () -> Unit,
    onHaptic: (HapticEffect) -> Unit,
    modifier: Modifier = Modifier,
    onApplyCenterDab: () -> Unit = {},
    onSampleCenterHeight: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val densitySpacing = LocalLinkpointDensity.current
    val isKeypadActive = LocalKeypadMode.current.isKeypadActive

    Column(
        verticalArrangement = Arrangement.spacedBy(densitySpacing.listSpacing),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = densitySpacing.listSpacing, vertical = densitySpacing.itemSpacing)
            .testTag("terrain_sculpt_docked_panel"),
    ) {
        if (!canTerraform) {
            val blockedMsg = if (regionBlocksTerraform) {
                stringResource(R.string.world_terrain_sculpt_blocked_region_detail)
            } else {
                stringResource(R.string.world_terrain_sculpt_blocked_parcel_detail)
            }
            Text(
                text = blockedMsg,
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("terrain_sculpt_dock_blocked_banner"),
            )
        }

        // Top Row: Scrollable horizontal strip of all 6 TerraformAction pill chips
        val orderedActions = listOf(
            TerraformAction.RAISE,
            TerraformAction.LOWER,
            TerraformAction.FLATTEN,
            TerraformAction.SMOOTH,
            TerraformAction.NOISE,
            TerraformAction.REVERT,
        )
        LinkpointHorizontalScrollStrip(
            horizontalArrangement = Arrangement.spacedBy(densitySpacing.itemSpacing),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .testTag("terrain_sculpt_action_strip"),
        ) {
            for (item in orderedActions) {
                val isSelected = action == item
                ThemedChip(
                    selected = isSelected,
                    onClick = {
                        onSelectAction(item)
                        onHaptic(HapticEffect.CHIP_TAP)
                    },
                    label = { Text(stringResource(item.labelRes())) },
                    leadingIcon = {
                        Icon(
                            imageVector = item.sculptIcon(),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("terrain_sculpt_action_${item.name.lowercase()}"),
                )
            }
        }

        // Middle Row: Compact Radius (2..12 m) and Strength (5..100%) sliders side by side
        Row(
            horizontalArrangement = Arrangement.spacedBy(densitySpacing.listSpacing),
            modifier = Modifier.fillMaxWidth(),
        ) {
            TerrainCompactSliderCard(
                label = stringResource(R.string.world_terrain_sculpt_radius_label),
                valueText = stringResource(
                    R.string.world_terrain_sculpt_radius_value,
                    LocaleFormatters.formatDecimal(radiusMeters, decimals = 1),
                ),
                value = radiusMeters,
                valueRange = 2f..12f,
                stepSize = 0.5f,
                onValueChange = onRadiusChange,
                sliderTestTag = "terrain_sculpt_radius_slider",
                modifier = Modifier.weight(1f),
            )
            TerrainCompactSliderCard(
                label = stringResource(R.string.world_terrain_sculpt_strength_label),
                valueText = stringResource(
                    R.string.world_terrain_sculpt_strength_value,
                    (strengthFraction * 100f).roundToInt().coerceIn(5, 100),
                ),
                value = strengthFraction,
                valueRange = 0.05f..1.0f,
                stepSize = 0.05f,
                onValueChange = onStrengthChange,
                sliderTestTag = "terrain_sculpt_strength_slider",
                modifier = Modifier.weight(1f),
            )
        }

        if (isKeypadActive) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(densitySpacing.itemSpacing),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("terrain_sculpt_keypad_actions_row"),
            ) {
                ThemedButton(
                    onClick = {
                        onApplyCenterDab()
                        onHaptic(HapticEffect.CHIP_TAP)
                    },
                    enabled = canTerraform,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("terrain_sculpt_keypad_apply_dab"),
                ) {
                    Text(
                        text = stringResource(R.string.world_terrain_sculpt_keypad_apply_dab),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = {
                        onSampleCenterHeight()
                        onHaptic(HapticEffect.CHIP_TAP)
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("terrain_sculpt_keypad_sample_center_z"),
                ) {
                    Text(
                        text = stringResource(R.string.world_terrain_sculpt_keypad_sample_center_z),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Bottom Utility Row: Sculpt | Camera toggle, Sample Z eyedropper, and S / M / L brush size
        val segmentTrackBg = cs.hudOverlaySurface(look, cs.surfaceContainerLowest)
        val segmentTrackBorder = cs.hudOverlayBorderColor(
            look = look,
            baseColor = cs.outlineVariant,
            surfaceBackground = segmentTrackBg,
        )
        LinkpointHorizontalScrollStrip(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("terrain_sculpt_utility_row"),
        ) {
            // Segmented Toggle: Sculpt | Camera
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.segShape,
                containerColor = segmentTrackBg,
                border = look.borderStroke(
                    color = segmentTrackBorder,
                    width = look.hudOverlayBorderWidth,
                ),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(2.dp)
                        .selectableGroup(),
                ) {
                    TerrainSegmentButton(
                        label = stringResource(R.string.world_terrain_sculpt_mode_sculpt),
                        selected = !cameraMode,
                        onClick = {
                            onCameraModeChange(false)
                            onHaptic(HapticEffect.CHIP_TAP)
                        },
                        testTag = "terrain_sculpt_mode_sculpt",
                    )
                    TerrainSegmentButton(
                        label = stringResource(R.string.world_terrain_sculpt_mode_camera),
                        selected = cameraMode,
                        onClick = {
                            onCameraModeChange(true)
                            onHaptic(HapticEffect.CHIP_TAP)
                        },
                        testTag = "terrain_sculpt_mode_camera",
                    )
                }
            }

            Spacer(Modifier.width(densitySpacing.itemSpacing))

            // Eyedropper Button: Sample Z (or locked elevation badge)
            val sampleLabel = when {
                sampleMode -> stringResource(R.string.world_terrain_sculpt_sample_z_picking)

                lockedHeightMeters != null -> stringResource(
                    R.string.world_terrain_sculpt_sample_z_locked,
                    LocaleFormatters.formatDecimal(lockedHeightMeters, decimals = 1),
                )

                else -> stringResource(R.string.world_terrain_sculpt_sample_z)
            }
            val sampleBg = when {
                sampleMode -> cs.hudOverlaySurface(look, cs.primaryContainer)
                lockedHeightMeters != null -> cs.hudOverlaySurface(look, cs.secondaryContainer)
                else -> cs.hudOverlaySurface(look, cs.surfaceContainerHigh)
            }
            val sampleBorderColor = when {
                sampleMode -> cs.hudOverlayBorderColor(
                    look = look,
                    baseColor = cs.primary,
                    surfaceBackground = sampleBg,
                )

                lockedHeightMeters != null -> cs.hudOverlayBorderColor(
                    look = look,
                    baseColor = lp.warn,
                    surfaceBackground = sampleBg,
                )

                else -> cs.hudOverlayBorderColor(
                    look = look,
                    baseColor = cs.outlineVariant,
                    surfaceBackground = sampleBg,
                )
            }
            val sampleContentColor = when {
                sampleMode -> cs.onPrimaryContainer
                lockedHeightMeters != null -> cs.onSecondaryContainer
                else -> cs.onSurface
            }
            val sampleInteractionSource = remember { MutableInteractionSource() }
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.buttonShape,
                containerColor = sampleBg,
                contentColor = sampleContentColor,
                border = look.borderStroke(
                    color = sampleBorderColor,
                    width = look.controlBorderWidth,
                ),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(look.buttonShape)
                    .linkpointFocusRingIndicator(
                        interactionSource = sampleInteractionSource,
                        shape = look.buttonShape,
                    )
                    .linkpointBringIntoViewOnFocus()
                    .audioClickable(
                        interactionSource = sampleInteractionSource,
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = {
                            if (lockedHeightMeters != null && !sampleMode) {
                                onClearLockedHeight()
                            } else {
                                onToggleSampleMode()
                            }
                            onHaptic(HapticEffect.CHIP_TAP)
                        },
                    )
                    .testTag("terrain_sculpt_sample_z"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = densitySpacing.listSpacing),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densitySpacing.compactSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.World.TargetCrosshair,
                            contentDescription = null,
                            tint = when {
                                sampleMode -> cs.onPrimaryContainer
                                lockedHeightMeters != null -> lp.warn
                                else -> cs.primary
                            },
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = sampleLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = sampleContentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Spacer(Modifier.width(densitySpacing.itemSpacing))

            // Brush Size Selector: S / M / L
            val selectedSegmentBorder = cs.hudOverlayBorderColor(
                look = look,
                baseColor = cs.primary,
                surfaceBackground = segmentTrackBg,
            )
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.segShape,
                containerColor = segmentTrackBg,
                border = look.borderStroke(
                    color = segmentTrackBorder,
                    width = look.hudOverlayBorderWidth,
                ),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(2.dp)
                        .selectableGroup(),
                ) {
                    val sizes = listOf(
                        0 to stringResource(R.string.world_terrain_sculpt_size_small_short),
                        1 to stringResource(R.string.world_terrain_sculpt_size_medium_short),
                        2 to stringResource(R.string.world_terrain_sculpt_size_large_short),
                    )
                    for ((sizeCode, shortLabel) in sizes) {
                        val isSelected = brushSize == sizeCode
                        val sizeInteractionSource = remember(sizeCode) { MutableInteractionSource() }
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = look.segShape,
                            containerColor = if (isSelected) {
                                look.segActiveContainer
                            } else {
                                Color.Transparent
                            },
                            border = if (isSelected) {
                                look.borderStroke(
                                    color = selectedSegmentBorder,
                                    width = look.controlBorderWidth,
                                )
                            } else {
                                null
                            },
                            useDefaultBorder = false,
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(look.segShape)
                                    .linkpointFocusRingIndicator(
                                        interactionSource = sizeInteractionSource,
                                        shape = look.segShape,
                                    )
                                    .linkpointBringIntoViewOnFocus()
                                    .audioSelectable(
                                        selected = isSelected,
                                        interactionSource = sizeInteractionSource,
                                        indication = LocalIndication.current,
                                        role = Role.Tab,
                                        onClick = {
                                            onSelectBrushSize(sizeCode)
                                            onHaptic(HapticEffect.CHIP_TAP)
                                        },
                                    )
                                    .testTag("terrain_sculpt_size_$sizeCode"),
                            ) {
                                Text(
                                    text = shortLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) look.segActiveContent else look.segInactiveContent,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TerrainCompactSliderCard(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    stepSize: Float,
    onValueChange: (Float) -> Unit,
    sliderTestTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densitySpacing = LocalLinkpointDensity.current
    val cardShape = look.cardShape
    val cardBg = cs.hudOverlaySurface(look, cs.surfaceContainerLow)
    val cardBorder = cs.hudOverlayBorderColor(
        look = look,
        baseColor = cs.outlineVariant,
        surfaceBackground = cardBg,
    )
    val sliderInteractionSource = remember { MutableInteractionSource() }
    val clampedValue = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val handleDpadKeyEvent: (KeyEvent) -> Boolean = { event ->
        if (event.type != KeyEventType.KeyDown) {
            false
        } else {
            when (event.key) {
                Key.DirectionLeft -> {
                    val next = stepPrecisionSliderValue(clampedValue, -stepSize, valueRange)
                    if (next != clampedValue) {
                        onValueChange(next)
                    }
                    true
                }

                Key.DirectionRight -> {
                    val next = stepPrecisionSliderValue(clampedValue, stepSize, valueRange)
                    if (next != clampedValue) {
                        onValueChange(next)
                    }
                    true
                }

                else -> false
            }
        }
    }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = cardShape,
        containerColor = cardBg,
        border = look.borderStroke(
            color = cardBorder,
            width = look.hudOverlayBorderWidth,
        ),
        modifier = modifier,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(densitySpacing.microSpacing),
            modifier = Modifier.padding(
                horizontal = densitySpacing.itemSpacing,
                vertical = densitySpacing.compactSpacing,
            ),
        ) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedSlider(
                value = clampedValue,
                onValueChange = onValueChange,
                valueRange = valueRange,
                interactionSource = sliderInteractionSource,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointFocusRingIndicator(
                        interactionSource = sliderInteractionSource,
                        shape = cardShape,
                    )
                    .linkpointDpadCapture(
                        shape = cardShape,
                        interactionSource = sliderInteractionSource,
                        baseStateDescription = valueText,
                        onNavigationKeyEvent = handleDpadKeyEvent,
                        onCapturedKeyEvent = handleDpadKeyEvent,
                    )
                    .semantics(mergeDescendants = true) {
                        contentDescription = label
                        stateDescription = valueText
                    }
                    .testTag(sliderTestTag)
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val minHeightPx = 48.dp.roundToPx()
                        val height = maxOf(placeable.height, minHeightPx)
                        layout(placeable.width, height) {
                            placeable.placeRelative(0, (height - placeable.height) / 2)
                        }
                    },
            )
        }
    }
}

@Composable
private fun TerrainSegmentButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densitySpacing = LocalLinkpointDensity.current
    val selectedBorder = cs.hudOverlayBorderColor(
        look = look,
        baseColor = cs.primary,
        surfaceBackground = cs.hudOverlaySurface(look, cs.surfaceContainerLowest),
    )
    val interactionSource = remember { MutableInteractionSource() }
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.segShape,
        containerColor = if (selected) look.segActiveContainer else Color.Transparent,
        border = if (selected) {
            look.borderStroke(
                color = selectedBorder,
                width = look.controlBorderWidth,
            )
        } else {
            null
        },
        useDefaultBorder = false,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .clip(look.segShape)
                .linkpointFocusRingIndicator(
                    interactionSource = interactionSource,
                    shape = look.segShape,
                )
                .linkpointBringIntoViewOnFocus()
                .audioSelectable(
                    selected = selected,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Tab,
                    onClick = onClick,
                )
                .padding(horizontal = densitySpacing.listSpacing)
                .testTag(testTag),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) look.segActiveContent else look.segInactiveContent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun WorldScreenState.WorldTerrainSculptDockedPanelHost(
    modifier: Modifier = Modifier,
) {
    val terrainParcel = host.session.parcel.collectAsStateWithLifecycle().value
    val terrainRegion = host.session.region.collectAsStateWithLifecycle().value
    val terrainCanTerraform = host.session.canTerraformCurrentParcel(
        parcel = terrainParcel,
        region = terrainRegion,
    )
    TerrainSculptDockedPanel(
        action = terrainSculptAction,
        brushSize = terrainSculptBrushSize,
        radiusMeters = terrainSculptRadiusMeters,
        strengthFraction = terrainSculptStrength,
        cameraMode = terrainSculptCameraMode,
        sampleMode = terrainSculptSampleMode,
        lockedHeightMeters = terrainSculptLockedHeight,
        canTerraform = terrainCanTerraform,
        regionBlocksTerraform = terrainRegion?.blockTerraform == true,
        onSelectAction = { nextAction ->
            terrainSculptAction = nextAction
            if (nextAction != TerraformAction.FLATTEN) {
                terrainSculptSampleMode = false
            }
        },
        onSelectBrushSize = { nextSize ->
            terrainSculptBrushSize = nextSize.coerceIn(0, 2)
            terrainSculptRadiusMeters = terrainBrushSizeDefaultRadius(nextSize)
        },
        onRadiusChange = { terrainSculptRadiusMeters = it.coerceIn(2f, 12f) },
        onStrengthChange = { terrainSculptStrength = it.coerceIn(0.05f, 1.0f) },
        onCameraModeChange = { terrainSculptCameraMode = it },
        onToggleSampleMode = {
            terrainSculptSampleMode = !terrainSculptSampleMode
            if (terrainSculptSampleMode) {
                terrainSculptCameraMode = false
            }
        },
        onClearLockedHeight = { terrainSculptLockedHeight = null },
        onHaptic = performHaptic,
        onApplyCenterDab = {
            val _ = renderer.triggerTerrainReticleAction(sampleOverride = false)
        },
        onSampleCenterHeight = {
            val _ = renderer.triggerTerrainReticleAction(sampleOverride = true)
        },
        modifier = modifier,
    )
}
