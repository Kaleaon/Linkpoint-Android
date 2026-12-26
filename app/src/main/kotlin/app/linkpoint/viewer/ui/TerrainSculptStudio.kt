package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudDisabledOverlaySurface
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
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
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier.testTag("terrain_sculpt_top_pill_container"),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            containerColor = cs.hudOverlaySurface(look),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("terrain_sculpt_top_pill"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densitySpacing.compactSpacing),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f, fill = false),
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

                if (blockedText != null) {
                    val blockedBg = cs.hudOverlaySurface(look, cs.errorContainer)
                    val blockedBorder = cs.hudOverlayBorderColor(
                        look = look,
                        baseColor = cs.error,
                        surfaceBackground = blockedBg,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .clip(look.badgeShape)
                            .background(blockedBg)
                            .border(look.hudOverlayBorderWidth, blockedBorder, look.badgeShape)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .linkpointPoliteStatus(mergeDescendants = true)
                            .testTag("terrain_sculpt_blocked_status"),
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
                } else {
                    val telemetryBg = cs.hudOverlaySurface(look, cs.surfaceContainerLowest)
                    val telemetryBorder = cs.hudOverlayBorderColor(
                        look = look,
                        baseColor = cs.outlineVariant,
                        surfaceBackground = telemetryBg,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clip(look.badgeShape)
                            .background(telemetryBg)
                            .border(look.hudOverlayBorderWidth, telemetryBorder, look.badgeShape)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("terrain_sculpt_telemetry_pill"),
                    ) {
                        Text(
                            text = elevationLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (lockedHeightMeters != null) lp.warn else cs.primary,
                            maxLines = 1,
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
                    Spacer(Modifier.weight(1f))
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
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
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(look.buttonShape)
                            .background(undoBg)
                            .border(look.hudOverlayBorderWidth, undoBorder, look.buttonShape)
                            .clickable(
                                enabled = undoEnabled,
                                role = Role.Button,
                                onClick = onUndo,
                            )
                            .padding(horizontal = 10.dp)
                            .semantics { contentDescription = undoCd }
                            .testTag("terrain_sculpt_undo_button"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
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
                            )
                        }
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(look.buttonShape)
                            .clickable(
                                role = Role.Button,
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
        }

        if (!undoFeedback.isNullOrBlank()) {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                modifier = Modifier
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("terrain_sculpt_feedback_pill"),
            ) {
                Text(
                    text = undoFeedback,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurface,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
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
    val litBars = (fraction * 4f).roundToInt().coerceIn(1, 4)
    val heights = listOf(6.dp, 8.dp, 12.dp, 10.dp)
    val activeColor = if (active) cs.primary else cs.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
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
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val densitySpacing = LocalLinkpointDensity.current

    Column(
        verticalArrangement = Arrangement.spacedBy(densitySpacing.listSpacing),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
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
            horizontalArrangement = Arrangement.spacedBy(8.dp),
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
            horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                onValueChange = onStrengthChange,
                sliderTestTag = "terrain_sculpt_strength_slider",
                modifier = Modifier.weight(1f),
            )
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
            modifier = Modifier.fillMaxWidth(),
        ) {
            // Segmented Toggle: Sculpt | Camera
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(look.segShape)
                    .background(segmentTrackBg)
                    .border(look.hudOverlayBorderWidth, segmentTrackBorder, look.segShape)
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

            Spacer(Modifier.width(8.dp))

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
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(look.buttonShape)
                    .background(sampleBg)
                    .border(
                        width = look.controlBorderWidth,
                        color = sampleBorderColor,
                        shape = look.buttonShape,
                    )
                    .linkpointBringIntoViewOnFocus()
                    .clickable(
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
                    .padding(horizontal = 12.dp)
                    .testTag("terrain_sculpt_sample_z"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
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
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            // Brush Size Selector: S / M / L
            val selectedSegmentBorder = cs.hudOverlayBorderColor(
                look = look,
                baseColor = cs.primary,
                surfaceBackground = segmentTrackBg,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(look.segShape)
                    .background(segmentTrackBg)
                    .border(look.hudOverlayBorderWidth, segmentTrackBorder, look.segShape)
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
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(look.segShape)
                            .background(if (isSelected) look.segActiveContainer else Color.Transparent)
                            .then(
                                if (isSelected) {
                                    Modifier.border(look.controlBorderWidth, selectedSegmentBorder, look.segShape)
                                } else {
                                    Modifier
                                },
                            )
                            .linkpointBringIntoViewOnFocus()
                            .clickable(
                                role = Role.Tab,
                                onClick = {
                                    onSelectBrushSize(sizeCode)
                                    onHaptic(HapticEffect.CHIP_TAP)
                                },
                            )
                            .semantics { selected = isSelected }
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

@Composable
private fun TerrainCompactSliderCard(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    sliderTestTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val cardShape = look.cardShape
    val cardBg = cs.hudOverlaySurface(look, cs.surfaceContainerLow)
    val cardBorder = cs.hudOverlayBorderColor(
        look = look,
        baseColor = cs.outlineVariant,
        surfaceBackground = cardBg,
    )
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .clip(cardShape)
            .background(cardBg)
            .border(look.hudOverlayBorderWidth, cardBorder, cardShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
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
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.primary,
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag(sliderTestTag),
        ) {
            ThemedSlider(
                value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                onValueChange = onValueChange,
                valueRange = valueRange,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = label },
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
    val selectedBorder = cs.hudOverlayBorderColor(
        look = look,
        baseColor = cs.primary,
        surfaceBackground = cs.hudOverlaySurface(look, cs.surfaceContainerLowest),
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(look.segShape)
            .background(if (selected) look.segActiveContainer else Color.Transparent)
            .then(
                if (selected) {
                    Modifier.border(look.controlBorderWidth, selectedBorder, look.segShape)
                } else {
                    Modifier
                },
            )
            .linkpointBringIntoViewOnFocus()
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp)
            .semantics { this.selected = selected }
            .testTag(testTag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) look.segActiveContent else look.segInactiveContent,
            maxLines = 1,
        )
    }
}
