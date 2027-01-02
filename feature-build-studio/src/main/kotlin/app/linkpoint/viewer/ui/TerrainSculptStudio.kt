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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelSpineContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.stepPrecisionSliderValue
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlin.math.roundToInt
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/** Maps normalized brush strength (`0.05..1.0`) to simulator `ModifyLand` `seconds` (`0.05..2.0`). */
fun terrainStrengthToSeconds(strengthFraction: Float): Float {
    val clamped = strengthFraction.coerceIn(0.05f, 1.0f)
    return (0.05f + (clamped - 0.05f) / 0.95f * 1.95f).coerceIn(0.05f, 2.0f)
}

/** Brush size presets (`Small = 0`, `Medium = 1`, `Large = 2`) with matching radius defaults. */
fun terrainBrushSizeDefaultRadius(brushSize: Int): Float = when (brushSize.coerceIn(0, 2)) {
    0 -> 2.0f
    1 -> 4.0f
    else -> 8.0f
}

fun TerraformAction.sculptIcon(): ImageVector = when (this) {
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
fun TerrainSculptTopStatusPill(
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
        stringResource(BuildStudioR.string.world_terrain_sculpt_elevation_z, LocaleFormatters.formatDecimal(effectiveElevation, decimals = 1))
    } else {
        stringResource(BuildStudioR.string.world_terrain_sculpt_elevation_unknown)
    }
    val blockedText = when {
        regionBlocksTerraform -> viewerStringResource("world_terrain_sculpt_blocked_region", "Region blocks terraforming")
        !canTerraform -> viewerStringResource("world_terrain_sculpt_blocked_parcel", "Parcel blocks terraforming")
        else -> null
    }
    val undoCd = stringResource(BuildStudioR.string.world_terrain_sculpt_undo_cd)
    val closeCd = stringResource(BuildStudioR.string.world_terrain_sculpt_close_cd)
    val pressureFraction = (stylusPressure ?: strengthFraction).coerceIn(0.05f, 1.0f)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(densitySpacing.microSpacing),
        modifier = modifier.testTag("terrain_sculpt_top_pill_container"),
    ) {
        val titleRow: @Composable (Modifier) -> Unit = { titleModifier ->
            val innerCs = MaterialTheme.colorScheme
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densitySpacing.compactSpacing),
                modifier = titleModifier,
            ) {
                Icon(
                    imageVector = if (blockedText != null) LinkpointIcons.System.Locked else LinkpointIcons.World.BuildTools,
                    contentDescription = null,
                    tint = if (blockedText != null) innerCs.error else innerCs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(BuildStudioR.string.world_terrain_sculpt_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = innerCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val statusOrTelemetryPill: @Composable (Modifier) -> Unit = { pillModifier ->
            val innerCs = MaterialTheme.colorScheme
            if (blockedText != null) {
                val blockedBg = innerCs.hudOverlaySurface(look, innerCs.errorContainer)
                val blockedBorder = innerCs.hudOverlayBorderColor(
                    look = look,
                    baseColor = innerCs.error,
                    surfaceBackground = blockedBg,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = blockedBg,
                    contentColor = innerCs.onErrorContainer,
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
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                val telemetryBg = innerCs.hudOverlaySurface(look, innerCs.surfaceContainerLowest)
                val telemetryBorder = innerCs.hudOverlayBorderColor(
                    look = look,
                    baseColor = innerCs.outlineVariant,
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
                    val contentCs = MaterialTheme.colorScheme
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
                            color = if (lockedHeightMeters != null) lp.warn else contentCs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        ThemedVerticalDivider(
                            modifier = Modifier.height(12.dp),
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
            val innerCs = MaterialTheme.colorScheme
            val stateTokens = rememberThemedControlStateTokens()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densitySpacing.microSpacing),
            ) {
                val undoEnabled = canTerraform && isConnected
                val undoBg = if (undoEnabled) {
                    innerCs.hudOverlaySurface(look, innerCs.surfaceContainerHigh)
                } else {
                    stateTokens.hudDisabledContainerColor
                }
                val undoBorder = if (undoEnabled) {
                    innerCs.hudOverlayBorderColor(
                        look = look,
                        baseColor = innerCs.outlineVariant,
                        surfaceBackground = undoBg,
                    )
                } else {
                    stateTokens.hudDisabledBorderColor
                }
                val undoInteractionSource = remember { MutableInteractionSource() }
                ThemedSurface(
                    onClick = onUndo,
                    enabled = undoEnabled,
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.buttonShape,
                    containerColor = undoBg,
                    border = look.borderStroke(
                        color = undoBorder,
                        width = look.hudOverlayBorderWidth,
                        enforceContrast = undoEnabled,
                    ),
                    interactionSource = undoInteractionSource,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(look.buttonShape)
                        .semantics {
                            role = Role.Button
                            contentDescription = undoCd
                        }
                        .testTag("terrain_sculpt_undo_button"),
                ) {
                    val frostedCs = MaterialTheme.colorScheme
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
                                tint = if (undoEnabled) frostedCs.primary else stateTokens.hudDisabledContentColor,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(BuildStudioR.string.world_terrain_sculpt_undo),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (undoEnabled) frostedCs.onSurface else stateTokens.hudDisabledContentColor,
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
                        .themedInteractiveState(
                            interactionSource = closeInteractionSource,
                            shape = look.buttonShape,
                            stateTokens = stateTokens,
                        )
                        .audioClickable(
                            interactionSource = closeInteractionSource,
                            indication = LocalIndication.current,
                            role = Role.Button,
                            // activeTool's transition owns DRAWER_CLOSE, so don't add a second cue.
                            // ui-audio-quiet: closing terrain sculpt studio emits tool panel close audio
                            sound = null,
                            onClick = onClose,
                        )
                        .semantics { contentDescription = closeCd }
                        .testTag("terrain_sculpt_close_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = null,
                        tint = innerCs.onSurfaceVariant,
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
            ThemedViewportOverlay(
                shape = look.badgeShape,
                modifier = Modifier
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("terrain_sculpt_feedback_pill"),
            ) {
                Text(
                    text = undoFeedback,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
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
fun TerrainSculptDockedPanel(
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
    val panelStyle = panelChromeStyle(
        pack = LocalLinkpointLayout.current,
        accentColor = cs.primary,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        resolvedLook = look,
        glassEnabled = LocalGlassEffectsEnabled.current,
    )

    PanelSpineContainer(
        spine = panelStyle.spine,
        accentColor = cs.primary,
        modifier = modifier.testTag("terrain_sculpt_docked_panel"),
    ) { spineContentModifier ->
        Column(
            verticalArrangement = Arrangement.spacedBy(densitySpacing.listSpacing),
            modifier = spineContentModifier
                .padding(horizontal = densitySpacing.listSpacing, vertical = densitySpacing.itemSpacing),
        ) {
            if (!canTerraform) {
                val blockedMsg = if (regionBlocksTerraform) {
                    stringResource(BuildStudioR.string.world_terrain_sculpt_blocked_region_detail)
                } else {
                    stringResource(BuildStudioR.string.world_terrain_sculpt_blocked_parcel_detail)
                }
                ThemedInlineStatusBanner(
                    message = blockedMsg,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("terrain_sculpt_dock_blocked_banner"),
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
                    label = stringResource(BuildStudioR.string.world_terrain_sculpt_radius_label),
                    valueText = stringResource(BuildStudioR.string.world_terrain_sculpt_radius_value, LocaleFormatters.formatDecimal(radiusMeters, decimals = 1)),
                    value = radiusMeters,
                    valueRange = 2f..12f,
                    stepSize = 0.5f,
                    onValueChange = onRadiusChange,
                    sliderTestTag = "terrain_sculpt_radius_slider",
                    modifier = Modifier.weight(1f),
                )
                TerrainCompactSliderCard(
                    label = stringResource(BuildStudioR.string.world_terrain_sculpt_strength_label),
                    valueText = stringResource(BuildStudioR.string.world_terrain_sculpt_strength_value, (strengthFraction * 100f).roundToInt().coerceIn(5, 100)),
                    value = strengthFraction,
                    valueRange = 0.05f..1.0f,
                    stepSize = 0.05f,
                    onValueChange = onStrengthChange,
                    sliderTestTag = "terrain_sculpt_strength_slider",
                    modifier = Modifier.weight(1f),
                )
            }

            if (isKeypadActive) {
                AdaptiveCardActionBar(
                    actions = listOf(
                        AdaptiveCardButtonAction(
                            label = stringResource(BuildStudioR.string.world_terrain_sculpt_keypad_apply_dab),
                            onClick = {
                                onApplyCenterDab()
                                onHaptic(HapticEffect.CHIP_TAP)
                            },
                            enabled = canTerraform,
                            variant = ThemedButtonVariant.PRIMARY,
                            testTag = "terrain_sculpt_keypad_apply_dab",
                        ),
                        AdaptiveCardButtonAction(
                            label = stringResource(BuildStudioR.string.world_terrain_sculpt_keypad_sample_center_z),
                            onClick = {
                                onSampleCenterHeight()
                                onHaptic(HapticEffect.CHIP_TAP)
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            testTag = "terrain_sculpt_keypad_sample_center_z",
                        ),
                    ),
                    modifier = Modifier.testTag("terrain_sculpt_keypad_actions_row"),
                    strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                    horizontalSpacing = densitySpacing.itemSpacing,
                    verticalSpacing = densitySpacing.itemSpacing,
                )
            }

            // Bottom Utility Row: Sculpt | Camera toggle, Sample Z eyedropper, and S / M / L brush size
            LinkpointHorizontalScrollStrip(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("terrain_sculpt_utility_row"),
            ) {
                // Segmented Toggle: Sculpt | Camera
                ThemedSegmentedSelector(
                    options = listOf(
                        ThemedSegmentedOption(
                            value = false,
                            label = stringResource(BuildStudioR.string.world_terrain_sculpt_mode_sculpt),
                            testTag = "terrain_sculpt_mode_sculpt",
                        ),
                        ThemedSegmentedOption(
                            value = true,
                            label = stringResource(BuildStudioR.string.world_terrain_sculpt_mode_camera),
                            testTag = "terrain_sculpt_mode_camera",
                        ),
                    ),
                    selectedValue = cameraMode,
                    onSelect = { isCamera ->
                        onCameraModeChange(isCamera)
                        onHaptic(HapticEffect.CHIP_TAP)
                    },
                    role = Role.Tab,
                    fillMaxWidth = false,
                    compact = true,
                    useHudScrim = true,
                    hapticEffect = null,
                    sound = UiInteractionSound.SELECTION_TICK,
                )

                Spacer(Modifier.width(densitySpacing.itemSpacing))

                // Eyedropper Button: Sample Z (or locked elevation badge)
                val sampleLabel = when {
                    sampleMode -> stringResource(BuildStudioR.string.world_terrain_sculpt_sample_z_picking)
                    lockedHeightMeters != null -> stringResource(BuildStudioR.string.world_terrain_sculpt_sample_z_locked, LocaleFormatters.formatDecimal(lockedHeightMeters, decimals = 1))
                    else -> stringResource(BuildStudioR.string.world_terrain_sculpt_sample_z)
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
                    onClick = {
                        if (lockedHeightMeters != null && !sampleMode) {
                            onClearLockedHeight()
                        } else {
                            onToggleSampleMode()
                        }
                        onHaptic(HapticEffect.CHIP_TAP)
                    },
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.buttonShape,
                    containerColor = sampleBg,
                    contentColor = sampleContentColor,
                    border = look.borderStroke(
                        color = sampleBorderColor,
                        width = look.controlBorderWidth,
                    ),
                    interactionSource = sampleInteractionSource,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(look.buttonShape)
                        .linkpointBringIntoViewOnFocus()
                        .semantics { role = Role.Button }
                        .testTag("terrain_sculpt_sample_z"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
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
                                    sampleMode -> contentCs.onPrimaryContainer
                                    lockedHeightMeters != null -> lp.warn
                                    else -> contentCs.primary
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
                ThemedSegmentedSelector(
                    options = listOf(
                        ThemedSegmentedOption(
                            value = 0,
                            label = stringResource(BuildStudioR.string.world_terrain_sculpt_size_small_short),
                            testTag = "terrain_sculpt_size_0",
                        ),
                        ThemedSegmentedOption(
                            value = 1,
                            label = stringResource(BuildStudioR.string.world_terrain_sculpt_size_medium_short),
                            testTag = "terrain_sculpt_size_1",
                        ),
                        ThemedSegmentedOption(
                            value = 2,
                            label = stringResource(BuildStudioR.string.world_terrain_sculpt_size_large_short),
                            testTag = "terrain_sculpt_size_2",
                        ),
                    ),
                    selectedValue = brushSize,
                    onSelect = { sizeCode ->
                        onSelectBrushSize(sizeCode)
                        onHaptic(HapticEffect.CHIP_TAP)
                    },
                    role = Role.Tab,
                    fillMaxWidth = false,
                    compact = true,
                    useHudScrim = true,
                    hapticEffect = null,
                    sound = UiInteractionSound.SELECTION_TICK,
                )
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
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(densitySpacing.microSpacing),
            modifier = Modifier.padding(
                horizontal = densitySpacing.itemSpacing,
                vertical = densitySpacing.compactSpacing,
            ),
        ) {
            ThemedAdaptiveKeyValueRow(
                labelWeight = 0.6f,
                valueWeight = 0.4f,
                rowVerticalAlignment = Alignment.CenterVertically,
                stackWidthThreshold = 260.dp,
                label = { labelModifier ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = labelModifier,
                    )
                },
                value = { valueModifier ->
                    Text(
                        text = valueText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = valueModifier,
                    )
                },
            )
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
