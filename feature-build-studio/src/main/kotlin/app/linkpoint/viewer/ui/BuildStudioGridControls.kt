package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnFormRow
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalHingeSafeModalPaneMetrics
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Compact inline Grid & Frame bar placed at the top of [BuildStudioObjectTab]:
 * - World / Local / Reference coordinate frame chips (equal-width row, >= 48dp tall)
 * - Snap toggle chip (showing effective grid unit) + Grid Options dialog button
 * - Edit axis at root switch row anchoring gizmo pivot on the root prim
 * - Optional Reference prim picker row when [BuildCoordinateFrame.REFERENCE] is active
 */
@Composable
fun BuildStudioGridFrameBar(
    settings: BuildGridSettings,
    referenceCandidates: List<BuildReferenceCandidate>,
    selectedReferenceLocalId: Long?,
    enabled: Boolean,
    onSelectFrame: (BuildCoordinateFrame) -> Unit,
    onToggleSnap: (Boolean) -> Unit,
    onToggleEditAxisAtRoot: (Boolean) -> Unit,
    onSelectReferenceLocalId: (Long) -> Unit,
    onOpenGridOptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val performHaptic = rememberHapticPerformer()
    var referenceMenuExpanded by remember { mutableStateOf(false) }

    val formattedStep = LocaleFormatters.formatTrimmedDecimal(
        value = settings.effectiveLinearStepMeters.toDouble(),
        maxDecimals = 3,
    )
    val snapLabel = if (settings.snapEnabled) {
        stringResource(BuildStudioR.string.world_build_studio_grid_snap_on, formattedStep)
    } else {
        stringResource(BuildStudioR.string.world_build_studio_grid_snap_off)
    }

    ThemedSurface(
        containerColor = cs.surfaceContainerHigh,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .testTag("build_grid_frame_bar"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(BuildStudioR.string.world_build_studio_grid_frame_title),
                style = MaterialTheme.typography.labelLarge,
                color = contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                BuildCoordinateFrame.entries.forEach { frame ->
                    val labelRes = when (frame) {
                        BuildCoordinateFrame.WORLD -> BuildStudioR.string.world_build_studio_grid_frame_world
                        BuildCoordinateFrame.LOCAL -> BuildStudioR.string.world_build_studio_grid_frame_local
                        BuildCoordinateFrame.REFERENCE -> BuildStudioR.string.world_build_studio_grid_frame_reference
                    }
                    val tag = when (frame) {
                        BuildCoordinateFrame.WORLD -> "build_grid_frame_world"
                        BuildCoordinateFrame.LOCAL -> "build_grid_frame_local"
                        BuildCoordinateFrame.REFERENCE -> "build_grid_frame_reference"
                    }
                    ThemedChip(
                        selected = settings.frame == frame,
                        enabled = enabled,
                        onClick = {
                            performHaptic(HapticEffect.SELECTION_TICK)
                            onSelectFrame(frame)
                        },
                        label = {
                            Text(
                                text = stringResource(labelRes),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag(tag),
                    )
                }
            }

            val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            val hingePaneMetrics = LocalHingeSafeModalPaneMetrics.current
            val stackGridActionControls = currentEffectiveFontScale() >= 1.5f ||
                (hingePaneMetrics != null && hingePaneMetrics.isConstrained && hingePaneMetrics.paneWidthDp < 320.dp)
            val snapChip: @Composable (Modifier) -> Unit = { chipModifier ->
                ThemedChip(
                    selected = settings.snapEnabled,
                    enabled = enabled,
                    onClick = {
                        performHaptic(HapticEffect.SELECTION_TICK)
                        onToggleSnap(!settings.snapEnabled)
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.World.GridNetwork,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    label = {
                        Text(
                            text = snapLabel,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = chipModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_grid_snap_toggle"),
                )
            }
            val gridOptionsButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                ThemedButton(
                    onClick = onOpenGridOptions,
                    enabled = enabled,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_grid_options_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.Sliders,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_grid_options),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = LocalLinkpointDensity.current.compactSpacing),
                    )
                }
            }
            if (stackGridActionControls) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    snapChip(Modifier.fillMaxWidth())
                    gridOptionsButton(Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    snapChip(Modifier.weight(1f))
                    gridOptionsButton(Modifier.weight(1f))
                }
            }

            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_edit_axis_at_root_label),
                summary = stringResource(BuildStudioR.string.world_build_studio_edit_axis_at_root_summary),
                checked = settings.editAxisAtRoot,
                enabled = enabled,
                onCheckedChange = onToggleEditAxisAtRoot,
                modifier = Modifier.testTag("build_grid_edit_axis_at_root"),
            )

            if (settings.frame == BuildCoordinateFrame.REFERENCE) {
                val activeCandidate = referenceCandidates.firstOrNull { it.localId == selectedReferenceLocalId }
                    ?: referenceCandidates.lastOrNull()
                val selectorText = activeCandidate?.label
                    ?: stringResource(BuildStudioR.string.world_build_studio_grid_reference_none)
                Box(modifier = Modifier.fillMaxWidth()) {
                    ThemedButton(
                        onClick = { referenceMenuExpanded = true },
                        enabled = enabled && referenceCandidates.isNotEmpty(),
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("build_grid_reference_selector"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${stringResource(BuildStudioR.string.world_build_studio_grid_reference_label)}: $selectorText",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = LinkpointIcons.Nav.ArrowDropDown,
                                contentDescription = null,
                            )
                        }
                    }
                    ThemedDropdownMenu(
                        expanded = referenceMenuExpanded,
                        onDismissRequest = { referenceMenuExpanded = false },
                    ) {
                        referenceCandidates.forEach { candidate ->
                            ThemedDropdownMenuItem(
                                text = {
                                    Text(
                                        text = candidate.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                onClick = {
                                    onSelectReferenceLocalId(candidate.localId)
                                    referenceMenuExpanded = false
                                },
                                modifier = Modifier.testTag("build_grid_reference_item_${candidate.localId}"),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Toggle chips for Stretch Both Sides (default on) and Stretch Textures inside [BuildStudioSizeSection].
 */
@Composable
fun BuildStudioSizeStretchToggles(
    stretchBothSides: Boolean,
    stretchTextures: Boolean,
    enabled: Boolean,
    onToggleBothSides: (Boolean) -> Unit,
    onToggleStretchTextures: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val performHaptic = rememberHapticPerformer()
    ThemedFlowActionRow(
        modifier = modifier.fillMaxWidth(),
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) {
        ThemedChip(
            selected = stretchBothSides,
            enabled = enabled,
            onClick = {
                performHaptic(HapticEffect.SELECTION_TICK)
                onToggleBothSides(!stretchBothSides)
            },
            label = {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_size_stretch_both_sides),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("build_size_stretch_both_sides"),
        )
        ThemedChip(
            selected = stretchTextures,
            enabled = enabled,
            onClick = {
                performHaptic(HapticEffect.SELECTION_TICK)
                onToggleStretchTextures(!stretchTextures)
            },
            label = {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_size_stretch_textures),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("build_size_stretch_textures"),
        )
    }
}

/**
 * Grid Options dialog modeled on Firestorm `floater_build_options.xml`:
 * Units (0.01m..5.0m), Snap to sub-units, Rotation step (0.01..359.99 deg), and Decimal precision (0..7).
 */
@Composable
fun BuildStudioGridOptionsDialog(
    host: ViewerHost,
    settings: BuildGridSettings,
    onDismiss: () -> Unit,
    onSave: (BuildGridSettings) -> Unit,
) {
    BuildStudioGridOptionsDialog(
        settings = settings,
        onDismiss = onDismiss,
        onSave = onSave,
        modifier = Modifier.worldTextInputFocus(host.worldInput),
    )
}

/**
 * Decoupled Grid Options dialog that does not require [ViewerHost] or a live session.
 */
@Composable
fun BuildStudioGridOptionsDialog(
    settings: BuildGridSettings,
    onDismiss: () -> Unit,
    onSave: (BuildGridSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    var unitsText by remember(settings) {
        mutableStateOf(
            LocaleFormatters.formatTrimmedDecimal(
                value = settings.gridUnitMeters.toDouble(),
                maxDecimals = 3,
            ),
        )
    }
    var rotationStepText by remember(settings) {
        mutableStateOf(
            LocaleFormatters.formatTrimmedDecimal(
                value = settings.rotationStepDegrees.toDouble(),
                maxDecimals = 2,
            ),
        )
    }
    var snapSubUnits by remember(settings) { mutableStateOf(settings.snapToSubUnits) }
    var decimalPrecision by remember(settings) { mutableIntStateOf(settings.decimalPrecision) }
    var selectOwnedOnly by remember(settings) { mutableStateOf(settings.selectOwnedOnly) }
    var selectMovableOnly by remember(settings) { mutableStateOf(settings.selectMovableOnly) }
    var selectBySurrounding by remember(settings) { mutableStateOf(settings.selectBySurrounding) }
    var limitSelectDistance by remember(settings) { mutableStateOf(settings.limitSelectDistance) }
    var showLightRadius by remember(settings) { mutableStateOf(settings.showLightRadius) }
    var showSoundRadius by remember(settings) { mutableStateOf(settings.showSoundRadius) }
    var showHiddenSelection by remember(settings) { mutableStateOf(settings.showHiddenSelection) }
    var maxSelectDistanceText by remember(settings) {
        mutableStateOf(
            LocaleFormatters.formatTrimmedDecimal(
                value = settings.maxSelectDistanceMeters.toDouble(),
                maxDecimals = 1,
            ),
        )
    }
    var unitsError by remember { mutableStateOf<String?>(null) }
    var rotStepError by remember { mutableStateOf<String?>(null) }
    var maxDistError by remember { mutableStateOf<String?>(null) }

    val unitsRangeError = stringResource(BuildStudioR.string.world_build_studio_grid_units_range_error)
    val rotRangeError = stringResource(BuildStudioR.string.world_build_studio_grid_rotation_step_range_error)
    val maxDistRangeError = stringResource(BuildStudioR.string.world_build_studio_max_select_distance_range_error)

    ThemedDialog(
        title = stringResource(BuildStudioR.string.world_build_studio_grid_options_title),
        onDismissRequest = onDismiss,
        equalWidthButtons = true,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_grid_opt_cancel"),
            ) {
                Text(viewerStringResource("action_cancel", "Cancel"))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    val parsedUnits = LocaleFormatters.parseDecimalFloat(unitsText)
                    val parsedRot = LocaleFormatters.parseDecimalFloat(rotationStepText)
                    val parsedMaxDist = LocaleFormatters.parseDecimalFloat(maxSelectDistanceText)
                    val validUnits = parsedUnits != null &&
                        parsedUnits >= BuildGridSettings.MIN_GRID_UNIT_METERS &&
                        parsedUnits <= BuildGridSettings.MAX_GRID_UNIT_METERS
                    val validRot = parsedRot != null &&
                        parsedRot >= BuildGridSettings.MIN_ROTATION_STEP_DEGREES &&
                        parsedRot <= BuildGridSettings.MAX_ROTATION_STEP_DEGREES
                    val validMaxDist = !limitSelectDistance || (
                        parsedMaxDist != null &&
                            parsedMaxDist >= BuildGridSettings.MIN_MAX_SELECT_DISTANCE_METERS &&
                            parsedMaxDist <= BuildGridSettings.MAX_MAX_SELECT_DISTANCE_METERS
                        )
                    unitsError = if (validUnits) null else unitsRangeError
                    rotStepError = if (validRot) null else rotRangeError
                    maxDistError = if (validMaxDist) null else maxDistRangeError
                    if (validUnits && validRot && validMaxDist) {
                        val nextMaxDist = if (
                            parsedMaxDist != null &&
                            parsedMaxDist >= BuildGridSettings.MIN_MAX_SELECT_DISTANCE_METERS &&
                            parsedMaxDist <= BuildGridSettings.MAX_MAX_SELECT_DISTANCE_METERS
                        ) {
                            parsedMaxDist
                        } else {
                            settings.maxSelectDistanceMeters
                        }
                        onSave(
                            settings.copy(
                                gridUnitMeters = parsedUnits,
                                snapToSubUnits = snapSubUnits,
                                rotationStepDegrees = parsedRot,
                                decimalPrecision = decimalPrecision,
                                selectOwnedOnly = selectOwnedOnly,
                                selectMovableOnly = selectMovableOnly,
                                selectBySurrounding = selectBySurrounding,
                                limitSelectDistance = limitSelectDistance,
                                maxSelectDistanceMeters = nextMaxDist,
                                showLightRadius = showLightRadius,
                                showSoundRadius = showSoundRadius,
                                showHiddenSelection = showHiddenSelection,
                            ).sanitized(),
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_grid_opt_save"),
            ) {
                Text(viewerStringResource("automation_save_button", "Save"))
            }
        },
    ) {
        val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("build_grid_options_dialog"),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_grid_section_title))
            AdaptiveTwoColumnFormRow(
                horizontalSpacing = spacing,
                verticalSpacing = spacing,
                first = { fieldModifier ->
                    ThemedTextField(
                        value = unitsText,
                        onValueChange = {
                            unitsText = it
                            unitsError = null
                        },
                        label = { Text(stringResource(BuildStudioR.string.world_build_studio_grid_units_label)) },
                        isError = unitsError != null,
                        errorMessage = unitsError,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = fieldModifier
                            .then(modifier)
                            .testTag("build_grid_opt_units"),
                    )
                },
                second = { fieldModifier ->
                    ThemedTextField(
                        value = rotationStepText,
                        onValueChange = {
                            rotationStepText = it
                            rotStepError = null
                        },
                        label = { Text(stringResource(BuildStudioR.string.world_build_studio_grid_rotation_step_label)) },
                        isError = rotStepError != null,
                        errorMessage = rotStepError,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = fieldModifier
                            .then(modifier)
                            .testTag("build_grid_opt_rotation_step"),
                    )
                },
            )

            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_grid_sub_units_label),
                checked = snapSubUnits,
                onCheckedChange = { snapSubUnits = it },
                modifier = Modifier.testTag("build_grid_opt_sub_units"),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_grid_decimal_precision_label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    ThemedIconButton(
                        enabled = decimalPrecision > BuildGridSettings.MIN_DECIMAL_PRECISION,
                        onClick = {
                            decimalPrecision = (decimalPrecision - 1).coerceAtLeast(
                                BuildGridSettings.MIN_DECIMAL_PRECISION,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("build_grid_opt_precision_dec"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Decrease,
                            contentDescription = stringResource(BuildStudioR.string.world_build_studio_grid_precision_dec_cd),
                        )
                    }
                    Text(
                        text = LocaleFormatters.formatInteger(decimalPrecision),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("build_grid_opt_precision_value"),
                    )
                    ThemedIconButton(
                        enabled = decimalPrecision < BuildGridSettings.MAX_DECIMAL_PRECISION,
                        onClick = {
                            decimalPrecision = (decimalPrecision + 1).coerceAtMost(
                                BuildGridSettings.MAX_DECIMAL_PRECISION,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("build_grid_opt_precision_inc"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Add,
                            contentDescription = stringResource(BuildStudioR.string.world_build_studio_grid_precision_inc_cd),
                        )
                    }
                }
            }

            ThemedHorizontalDivider()

            ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_selection_filters_section_title))

            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_select_owned_only_label),
                summary = stringResource(BuildStudioR.string.world_build_studio_select_owned_only_summary),
                checked = selectOwnedOnly,
                onCheckedChange = { selectOwnedOnly = it },
                modifier = Modifier.testTag("build_grid_opt_select_owned_only"),
            )

            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_select_movable_only_label),
                summary = stringResource(BuildStudioR.string.world_build_studio_select_movable_only_summary),
                checked = selectMovableOnly,
                onCheckedChange = { selectMovableOnly = it },
                modifier = Modifier.testTag("build_grid_opt_select_movable_only"),
            )

            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_select_by_surrounding_label),
                summary = stringResource(BuildStudioR.string.world_build_studio_select_by_surrounding_summary),
                checked = selectBySurrounding,
                onCheckedChange = { selectBySurrounding = it },
                modifier = Modifier.testTag("build_grid_opt_select_by_surrounding"),
            )

            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_limit_select_distance_label),
                checked = limitSelectDistance,
                onCheckedChange = {
                    limitSelectDistance = it
                    if (!it) maxDistError = null
                },
                modifier = Modifier.testTag("build_grid_opt_limit_select_distance"),
            )

            ThemedTextField(
                value = maxSelectDistanceText,
                onValueChange = {
                    maxSelectDistanceText = it
                    maxDistError = null
                },
                enabled = limitSelectDistance,
                label = { Text(stringResource(BuildStudioR.string.world_build_studio_max_select_distance_label)) },
                supportingText = {
                    Text(stringResource(BuildStudioR.string.world_build_studio_max_select_distance_range_hint))
                },
                isError = maxDistError != null,
                errorMessage = maxDistError,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(modifier)
                    .testTag("build_grid_opt_max_select_distance"),
            )

            ThemedHorizontalDivider()

            ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_display_overlays_section_title))

            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_show_light_radius_label),
                summary = stringResource(BuildStudioR.string.world_build_studio_show_light_radius_summary),
                checked = showLightRadius,
                onCheckedChange = { showLightRadius = it },
                modifier = Modifier.testTag("build_grid_opt_show_light_radius"),
            )

            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_show_sound_radius_label),
                summary = stringResource(BuildStudioR.string.world_build_studio_show_sound_radius_summary),
                checked = showSoundRadius,
                onCheckedChange = { showSoundRadius = it },
                modifier = Modifier.testTag("build_grid_opt_show_sound_radius"),
            )

            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_show_hidden_selection_label),
                summary = stringResource(BuildStudioR.string.world_build_studio_show_hidden_selection_summary),
                checked = showHiddenSelection,
                onCheckedChange = { showHiddenSelection = it },
                modifier = Modifier.testTag("build_grid_opt_show_hidden_selection"),
            )
        }
    }
}
