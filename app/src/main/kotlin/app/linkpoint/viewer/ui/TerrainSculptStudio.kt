package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudDisabledOverlaySurface
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.subtleContainerTint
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
        verticalArrangement = Arrangement.spacedBy(densitySpacing.microSpacing),
        modifier = modifier.testTag("terrain_sculpt_top_pill_container"),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            shape = look.badgeShape,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("terrain_sculpt_top_pill"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densitySpacing.compactSpacing),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = densitySpacing.itemSpacing, vertical = densitySpacing.microSpacing),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densitySpacing.compactSpacing),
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
                    val blockedColors = cs.opaqueContainerColors(ContainerTone.ERROR)
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = blockedColors.container,
                        contentColor = blockedColors.content,
                        borderColor = cs.error,
                        modifier = Modifier
                            .weight(1f)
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
                                color = blockedColors.content,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = cs.hudOverlaySurface(look),
                        borderColor = cs.outlineVariant,
                        modifier = Modifier.testTag("terrain_sculpt_telemetry_pill"),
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
                    Spacer(Modifier.weight(1f))
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densitySpacing.microSpacing),
                ) {
                    val undoEnabled = canTerraform && isConnected
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.buttonShape,
                        containerColor = if (undoEnabled) {
                            cs.hudOverlaySurface(look)
                        } else {
                            cs.hudDisabledOverlaySurface(look)
                        },
                        border = look.borderStroke(color = cs.outlineVariant, enforceContrast = undoEnabled),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(look.buttonShape)
                            .clickable(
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
                                )
                            }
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
    val activeColor = if (active) cs.primary else cs.primary.copy(alpha = 0.72f)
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
                    .clip(look.badgeShape)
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
        LinkpointHorizontalScrollStrip(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            // Segmented Toggle: Sculpt | Camera
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.segShape,
                containerColor = cs.hudOverlaySurface(look),
                borderColor = cs.outlineVariant,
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
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.buttonShape,
                containerColor = when {
                    sampleMode -> cs.subtleContainerTint(ContainerTone.PRIMARY)
                    lockedHeightMeters != null -> cs.subtleContainerTint(ContainerTone.TERTIARY)
                    else -> cs.hudOverlaySurface(look)
                },
                border = look.borderStroke(
                    color = when {
                        sampleMode -> cs.primary
                        lockedHeightMeters != null -> lp.warn
                        else -> cs.outlineVariant
                    },
                ),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(look.buttonShape)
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
                            tint = if (lockedHeightMeters != null && !sampleMode) lp.warn else cs.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = sampleLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = cs.onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }

            Spacer(Modifier.width(densitySpacing.itemSpacing))

            // Brush Size Selector: S / M / L
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.segShape,
                containerColor = cs.hudOverlaySurface(look),
                borderColor = cs.outlineVariant,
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
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = look.buttonShape,
                            containerColor = if (isSelected) {
                                cs.subtleContainerTint(ContainerTone.PRIMARY)
                            } else {
                                Color.Transparent
                            },
                            border = if (isSelected) look.borderStroke(color = cs.primary) else null,
                            useDefaultBorder = false,
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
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
                                    color = if (isSelected) cs.primary else cs.onSurfaceVariant,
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
    onValueChange: (Float) -> Unit,
    sliderTestTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densitySpacing = LocalLinkpointDensity.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = cs.hudOverlaySurface(look),
        borderColor = cs.outlineVariant,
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
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary,
                )
            }
            ThemedSlider(
                value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                onValueChange = onValueChange,
                valueRange = valueRange,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = label }
                    .testTag(sliderTestTag),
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
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(look.buttonShape)
            .background(if (selected) cs.primaryContainer else Color.Transparent)
            .linkpointBringIntoViewOnFocus()
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = densitySpacing.listSpacing)
            .semantics { this.selected = selected }
            .testTag(testTag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
